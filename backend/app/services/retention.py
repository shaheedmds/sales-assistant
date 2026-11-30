"""Deletes stored audio past each user's retention window. Transcripts/analysis are kept (they're the
user's notes) until the customer or account is deleted."""
import logging
from datetime import timedelta

from sqlalchemy import select
from sqlalchemy.orm import Session

from app.core.database import utcnow
from app.integrations.storage import get_storage
from app.models import Recording, User
from app.models.enums import RecordingStatus

log = logging.getLogger("retention")


def apply_retention_all(db: Session) -> int:
    removed = 0
    for user in db.scalars(select(User).where(User.recording_retention_days.is_not(None), User.recording_retention_days > 0)):
        cutoff = utcnow() - timedelta(days=user.recording_retention_days)
        for rec in db.scalars(select(Recording).where(Recording.user_id == user.id, Recording.created_at < cutoff, Recording.cloud_storage_key.is_not(None))):
            get_storage().delete(rec.cloud_storage_key)
            rec.cloud_storage_key = None
            rec.processing_status = RecordingStatus.expired
            removed += 1
    db.commit()
    log.info("retention applied", extra={"status": f"removed={removed}"})
    return removed
