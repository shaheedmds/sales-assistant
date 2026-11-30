import logging

from app.core.config import get_settings
from app.core.database import session_factory
from app.pipeline.runner import PipelineRunner, StageRetry
from app.services.retention import apply_retention_all
from app.workers.celery_app import celery_app

log = logging.getLogger("worker")


@celery_app.task(bind=True, name="app.workers.tasks.process_call", max_retries=get_settings().pipeline_max_attempts)
def process_call(self, call_id: str) -> str:
    with session_factory()() as db:
        try:
            return PipelineRunner(db, call_id, get_settings().pipeline_max_attempts).run().value
        except StageRetry as e:
            # Exponential backoff: 30s, 60s, 120s, ...
            log.warning("retrying", extra={"call_id": call_id, "stage": e.stage})
            raise self.retry(countdown=30 * (2 ** self.request.retries), exc=e) from None


@celery_app.task(name="app.workers.tasks.apply_retention")
def apply_retention() -> int:
    with session_factory()() as db:
        return apply_retention_all(db)
