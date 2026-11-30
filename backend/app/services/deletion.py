"""Meaningful deletion: stored audio is removed from object storage before rows cascade away."""
import logging

from sqlalchemy import select
from sqlalchemy.orm import Session

from app.integrations.storage import get_storage
from app.models import Call, Customer, Recording, User

log = logging.getLogger("deletion")


def _delete_objects(recordings) -> int:
    n = 0
    for r in recordings:
        if r.cloud_storage_key:
            get_storage().delete(r.cloud_storage_key)
            n += 1
    return n


def delete_recording(db: Session, rec: Recording) -> None:
    _delete_objects([rec])
    if rec.call_id:
        call = db.get(Call, rec.call_id)
        if call and call.recording_id == rec.id:
            call.recording_id = None
    db.delete(rec)
    db.commit()


def delete_customer(db: Session, customer: Customer) -> None:
    call_ids = select(Call.id).where(Call.customer_id == customer.id)
    _delete_objects(db.scalars(select(Recording).where(Recording.call_id.in_(call_ids))).all())
    db.delete(customer)  # FK cascades: calls → recordings, transcripts, analyses, facts, drafts; actions → reminders, feedback; memory; interactions
    db.commit()


def delete_account(db: Session, user: User) -> int:
    n = _delete_objects(db.scalars(select(Recording).where(Recording.user_id == user.id)).all())
    db.delete(user)
    db.commit()
    log.info("account deleted", extra={"status": f"objects={n}"})
    return n
