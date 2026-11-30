"""Application settings. All secrets come from the environment (see .env.example); none are hard-coded."""
from functools import lru_cache
from typing import Literal

from pydantic import Field, SecretStr, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    environment: Literal["development", "test", "production"] = "development"
    api_prefix: str = "/api/v1"
    database_url: str = "postgresql+psycopg://sales:sales@localhost:5432/sales_assistant"
    redis_url: str = "redis://localhost:6379/0"
    cors_origins: list[str] = Field(default_factory=list)

    # --- auth ---
    jwt_secret: SecretStr = SecretStr("dev-only-change-me-dev-only-change-me")
    jwt_algorithm: str = "HS256"
    access_token_minutes: int = 15
    refresh_token_days: int = 30

    # --- background processing ---
    # "celery": enqueue to Redis/Celery (production). "inline": run in-process after the response (dev/tests).
    task_mode: Literal["celery", "inline"] = "celery"
    pipeline_max_attempts: int = 4
    # Wait between in-process retries (free-tier AI rate limits reset within a minute).
    inline_retry_backoff_s: float = 20.0

    # --- storage ---
    storage_backend: Literal["local", "s3"] = "local"
    local_storage_dir: str = "./data/recordings"
    # Fernet key (base64, 32 bytes) used to encrypt audio at rest for the local backend.
    storage_encryption_key: SecretStr | None = None
    s3_bucket: str | None = None
    s3_endpoint_url: str | None = None
    s3_region: str | None = None
    max_upload_mb: int = 200

    # --- AI providers ---
    llm_provider: Literal["anthropic", "openai", "groq", "scripted"] = "anthropic"
    anthropic_api_key: SecretStr | None = None
    anthropic_model: str = "claude-opus-5-5"
    openai_api_key: SecretStr | None = None
    openai_model: str | None = None
    stt_provider: Literal["deepgram", "openai", "groq", "scripted"] = "deepgram"
    deepgram_api_key: SecretStr | None = None
    deepgram_model: str = "nova-2"
    openai_stt_model: str = "whisper-1"
    groq_api_key: SecretStr | None = None
    groq_model: str = "openai/gpt-oss-120b"
    groq_stt_model: str = "whisper-large-v3"
    llm_timeout_seconds: float = 180.0

    # --- rate limiting ---
    rate_limit_enabled: bool = True
    auth_rate_per_minute: int = 10
    upload_rate_per_minute: int = 30

    @model_validator(mode="after")
    def _normalise(self) -> "Settings":
        # Hosted Postgres (Neon, Render, Heroku) hands out postgres:// URLs; we use the psycopg 3 driver.
        for prefix in ("postgres://", "postgresql://"):
            if self.database_url.startswith(prefix):
                self.database_url = "postgresql+psycopg://" + self.database_url[len(prefix):]
        return self

    @model_validator(mode="after")
    def _production_guards(self) -> "Settings":
        if self.environment == "production":
            if self.jwt_secret.get_secret_value().startswith("dev-only"):
                raise ValueError("JWT_SECRET must be set in production")
            if self.llm_provider == "scripted" or self.stt_provider == "scripted":
                raise ValueError("Scripted (test) AI providers cannot be used in production")
            if self.storage_backend == "local" and self.storage_encryption_key is None:
                raise ValueError("STORAGE_ENCRYPTION_KEY is required for local storage in production")
        return self


@lru_cache
def get_settings() -> Settings:
    return Settings()
