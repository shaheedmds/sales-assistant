"""Sliding-window rate limiter. In-process by default; use the Redis variant when running several
API instances so limits are shared."""
import threading
import time
from collections import defaultdict, deque

from fastapi import Request

from app.core.config import get_settings
from app.core.errors import AppError


class RateLimited(AppError):
    status_code = 429
    code = "rate_limited"


class InMemoryRateLimiter:
    def __init__(self) -> None:
        self._hits: dict[str, deque[float]] = defaultdict(deque)
        self._lock = threading.Lock()

    def hit(self, key: str, limit: int, window_s: float = 60.0) -> None:
        now = time.monotonic()
        with self._lock:
            q = self._hits[key]
            while q and now - q[0] > window_s:
                q.popleft()
            if len(q) >= limit:
                raise RateLimited("Too many requests, please slow down", details={"retry_after_s": int(window_s - (now - q[0])) + 1})
            q.append(now)

    def reset(self) -> None:
        with self._lock:
            self._hits.clear()


limiter = InMemoryRateLimiter()


def client_ip(request: Request) -> str:
    return request.client.host if request.client else "unknown"


def limit_auth(request: Request) -> None:
    s = get_settings()
    if s.rate_limit_enabled:
        limiter.hit(f"auth:{client_ip(request)}", s.auth_rate_per_minute)


def limit_upload(user_id: str) -> None:
    s = get_settings()
    if s.rate_limit_enabled:
        limiter.hit(f"upload:{user_id}", s.upload_rate_per_minute)
