"""Access tokens are short-lived JWTs. Refresh tokens are opaque, stored hashed, rotated on every use;
presenting a revoked refresh token revokes the whole family (likely theft)."""
import hashlib
import secrets
from datetime import timedelta

import jwt
from sqlalchemy import select, update
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.database import utcnow
from app.core.errors import Unauthorized
from app.models import RefreshToken, User


def _hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def create_access_token(user_id: str) -> str:
    s = get_settings()
    now = utcnow()
    payload = {"sub": user_id, "iat": int(now.timestamp()), "exp": int((now + timedelta(minutes=s.access_token_minutes)).timestamp()), "typ": "access"}
    return jwt.encode(payload, s.jwt_secret.get_secret_value(), algorithm=s.jwt_algorithm)


def decode_access_token(token: str) -> str:
    s = get_settings()
    try:
        payload = jwt.decode(token, s.jwt_secret.get_secret_value(), algorithms=[s.jwt_algorithm])
    except jwt.ExpiredSignatureError as e:
        raise Unauthorized("Access token expired", code="token_expired") from e
    except jwt.PyJWTError as e:
        raise Unauthorized("Invalid access token") from e
    if payload.get("typ") != "access" or not payload.get("sub"):
        raise Unauthorized("Invalid access token")
    return payload["sub"]


def issue_refresh_token(db: Session, user: User) -> str:
    token = secrets.token_urlsafe(48)
    db.add(RefreshToken(user_id=user.id, token_hash=_hash(token), expires_at=utcnow() + timedelta(days=get_settings().refresh_token_days)))
    return token


def rotate_refresh_token(db: Session, token: str) -> tuple[User, str]:
    row = db.scalar(select(RefreshToken).where(RefreshToken.token_hash == _hash(token)))
    if row is None:
        raise Unauthorized("Invalid refresh token")
    if row.revoked_at is not None:
        # Reuse of a rotated token: revoke every session of this user.
        db.execute(update(RefreshToken).where(RefreshToken.user_id == row.user_id, RefreshToken.revoked_at.is_(None)).values(revoked_at=utcnow()))
        db.commit()
        raise Unauthorized("Refresh token reuse detected; please sign in again", code="token_reuse")
    if row.expires_at < utcnow():
        raise Unauthorized("Refresh token expired", code="token_expired")
    user = db.get(User, row.user_id)
    if user is None:
        raise Unauthorized("Account no longer exists")
    row.revoked_at = utcnow()
    new = issue_refresh_token(db, user)
    return user, new


def revoke_refresh_token(db: Session, token: str) -> None:
    row = db.scalar(select(RefreshToken).where(RefreshToken.token_hash == _hash(token)))
    if row and row.revoked_at is None:
        row.revoked_at = utcnow()
