"""Object storage for recordings. Audio is always encrypted at rest:
- local: Fernet (AES-128-CBC + HMAC) with STORAGE_ENCRYPTION_KEY
- s3:    server-side encryption (SSE-S3 AES256) on an S3-compatible bucket
"""
import os
from abc import ABC, abstractmethod
from pathlib import Path

from cryptography.fernet import Fernet

from app.core.config import Settings, get_settings


class StorageError(Exception):
    pass


class Storage(ABC):
    @abstractmethod
    def put(self, key: str, data: bytes, content_type: str) -> None: ...
    @abstractmethod
    def get(self, key: str) -> bytes: ...
    @abstractmethod
    def delete(self, key: str) -> None: ...
    @abstractmethod
    def exists(self, key: str) -> bool: ...


def fernet_key(secret: bytes) -> bytes:
    """Accepts a Fernet key, or any other secret (e.g. a host-generated random value) which is
    stretched to a valid key with SHA-256."""
    try:
        Fernet(secret)
        return secret
    except ValueError:
        import base64
        import hashlib
        return base64.urlsafe_b64encode(hashlib.sha256(secret).digest())


class LocalEncryptedStorage(Storage):
    def __init__(self, root: str, key: bytes) -> None:
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True)
        self.fernet = Fernet(fernet_key(key))

    def _path(self, key: str) -> Path:
        p = (self.root / key).resolve()
        if not str(p).startswith(str(self.root.resolve())):
            raise StorageError("invalid key")
        return p

    def put(self, key: str, data: bytes, content_type: str) -> None:
        p = self._path(key)
        p.parent.mkdir(parents=True, exist_ok=True)
        tmp = p.with_suffix(".tmp")
        tmp.write_bytes(self.fernet.encrypt(data))
        os.replace(tmp, p)

    def get(self, key: str) -> bytes:
        p = self._path(key)
        if not p.exists():
            raise StorageError("object not found")
        return self.fernet.decrypt(p.read_bytes())

    def delete(self, key: str) -> None:
        p = self._path(key)
        if p.exists():
            p.unlink()

    def exists(self, key: str) -> bool:
        return self._path(key).exists()


class S3Storage(Storage):
    def __init__(self, s: Settings) -> None:
        import boto3

        if not s.s3_bucket:
            raise StorageError("S3_BUCKET is required")
        self.bucket = s.s3_bucket
        self.client = boto3.client("s3", endpoint_url=s.s3_endpoint_url, region_name=s.s3_region)

    def put(self, key: str, data: bytes, content_type: str) -> None:
        self.client.put_object(Bucket=self.bucket, Key=key, Body=data, ContentType=content_type, ServerSideEncryption="AES256")

    def get(self, key: str) -> bytes:
        return self.client.get_object(Bucket=self.bucket, Key=key)["Body"].read()

    def delete(self, key: str) -> None:
        self.client.delete_object(Bucket=self.bucket, Key=key)

    def exists(self, key: str) -> bool:
        try:
            self.client.head_object(Bucket=self.bucket, Key=key)
            return True
        except Exception:
            return False


_storage: Storage | None = None


def get_storage() -> Storage:
    global _storage
    if _storage is None:
        s = get_settings()
        if s.storage_backend == "s3":
            _storage = S3Storage(s)
        else:
            key = s.storage_encryption_key.get_secret_value().encode() if s.storage_encryption_key else None
            if key is None:
                if s.environment == "production":
                    raise StorageError("STORAGE_ENCRYPTION_KEY missing")
                # Development: a per-process key; files written won't survive a restart. Set the env var to persist.
                key = Fernet.generate_key()
            _storage = LocalEncryptedStorage(s.local_storage_dir, key)
    return _storage


def set_storage(storage: Storage | None) -> None:
    global _storage
    _storage = storage
