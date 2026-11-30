"""Starts the pipeline: Celery in production, in-process for development/tests (task_mode=inline)."""
import logging
import threading
import time
from datetime import UTC, timedelta

from fastapi import BackgroundTasks
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.database import session_factory, utcnow
from app.models import Call, PipelineStageRun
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


STALE_AFTER = timedelta(minutes=10)


def is_running(db: Session, call: Call) -> bool:
    """True only if the call is queued/processing AND something happened recently. A job killed by a
    server restart leaves the status behind; without this check it would block every retry forever."""
    if call.processing_status not in (ProcessingStatus.queued, ProcessingStatus.processing):
        return False
    last = db.scalar(select(func.max(func.coalesce(PipelineStageRun.finished_at, PipelineStageRun.started_at))).where(PipelineStageRun.call_id == call.id))
    if last is None:
        return False  # queued but no stage ever started → the job never ran
    if last.tzinfo is None:
        last = last.replace(tzinfo=UTC)
    return utcnow() - last < STALE_AFTER


def resume_interrupted() -> int:
    """Called at startup in inline mode: re-runs analyses cut off by a restart/redeploy."""
    if get_settings().task_mode != "inline":
        return 0
    with session_factory()() as db:
        ids = list(db.scalars(select(Call.id).where(Call.processing_status.in_([ProcessingStatus.queued, ProcessingStatus.processing]))))
    for call_id in ids:
        threading.Thread(target=run_inline, args=(call_id,), daemon=True, name=f"resume-{call_id[:8]}").start()
    if ids:
        log.info("resumed interrupted analyses", extra={"status": f"count={len(ids)}"})
    return len(ids)
