"""Starts the pipeline: Celery in production, in-process for development/tests (task_mode=inline)."""
import logging
import time

from fastapi import BackgroundTasks
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.database import session_factory
from app.models import Call
from app.models.enums import ProcessingStatus
from app.pipeline.runner import PipelineRunner, StageRetry

log = logging.getLogger("processing")


def run_inline(call_id: str, retries: int | None = None, backoff_s: float | None = None) -> ProcessingStatus:
    """Runs the pipeline in this process, retrying transient failures like the Celery task does."""
    attempts = retries if retries is not None else get_settings().pipeline_max_attempts
    backoff_s = get_settings().inline_retry_backoff_s if backoff_s is None else backoff_s
    for i in range(attempts):
        with session_factory()() as db:
            try:
                return PipelineRunner(db, call_id, attempts).run()
            except StageRetry:
                if i == attempts - 1:
                    break
                time.sleep(backoff_s * (2 ** i))
    with session_factory()() as db:
        call = db.get(Call, call_id)
        return call.processing_status if call else ProcessingStatus.failed


def enqueue(db: Session, call: Call, from_stage: str | None, background: BackgroundTasks | None) -> None:
    if from_stage:
        PipelineRunner(db, call.id).reset_from(from_stage)
    call.processing_status = ProcessingStatus.queued
    db.commit()
    if get_settings().task_mode == "celery":
        from app.workers.tasks import process_call
        process_call.delay(call.id)
    elif background is not None:
        background.add_task(run_inline, call.id)
    else:
        run_inline(call.id)
