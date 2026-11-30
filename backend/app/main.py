import logging
import time
import uuid

from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware

from app.api.v1 import actions, auth, calls, customers, insights, recordings
from app.core.config import get_settings
from app.core.errors import install_error_handlers
from app.core.logging import configure_logging

log = logging.getLogger("http")


def create_app() -> FastAPI:
    settings = get_settings()
    configure_logging()
    app = FastAPI(
        title="Sales Assistant API",
        version="0.1.0",
        description="Backend for the Sales Assistant Android app: recordings, transcription, call intelligence, customer memory and next best actions.",
    )
    if settings.cors_origins:
        app.add_middleware(CORSMiddleware, allow_origins=settings.cors_origins, allow_methods=["*"], allow_headers=["Authorization", "Content-Type"])
    install_error_handlers(app)

    @app.middleware("http")
    async def request_log(request: Request, call_next):
        rid = request.headers.get("x-request-id") or uuid.uuid4().hex[:12]
        start = time.perf_counter()
        response = await call_next(request)
        # Path only — never query strings or bodies (they can contain personal data).
        log.info(f"{request.method} {request.url.path} {response.status_code}",
                 extra={"request_id": rid, "duration_ms": int((time.perf_counter() - start) * 1000)})
        response.headers["x-request-id"] = rid
        return response

    for r in (auth.router, customers.router, calls.router, recordings.router, actions.router, insights.router):
        app.include_router(r, prefix=settings.api_prefix)

    @app.on_event("startup")
    def _resume() -> None:
        from app.services.processing import resume_interrupted
        try:
            resume_interrupted()
        except Exception:  # never block startup (e.g. migrations not applied yet in a test)
            log.exception("resume failed")

    @app.get("/health", tags=["ops"])
    def health():
        return {"status": "ok"}

    return app


app = create_app()
