"""All reads/writes of user-owned rows go through these helpers so ownership is always checked."""
import re
from typing import TypeVar

from sqlalchemy.orm import Session

from app.core.errors import NotFound
from app.models import Action, Call, Customer, Recording, Reminder, User

T = TypeVar("T")


def normalize_phone(raw: str | None) -> str | None:
    digits = re.sub(r"\D", "", raw or "")
    if len(digits) < 7:
        return None
    return digits[-10:] if len(digits) > 10 else digits


def owned_customer(db: Session, user: User, customer_id: str) -> Customer:
    c = db.get(Customer, customer_id)
    if c is None or c.user_id != user.id:
        raise NotFound("Customer not found")
    return c


def owned_call(db: Session, user: User, call_id: str) -> Call:
    c = db.get(Call, call_id)
    if c is None or c.user_id != user.id:
        raise NotFound("Call not found")
    return c


def owned_recording(db: Session, user: User, recording_id: str) -> Recording:
    r = db.get(Recording, recording_id)
    if r is None or r.user_id != user.id:
        raise NotFound("Recording not found")
    return r


def owned_action(db: Session, user: User, action_id: str) -> Action:
    a = db.get(Action, action_id)
    if a is None or a.user_id != user.id:
        raise NotFound("Action not found")
    return a


def owned_reminder(db: Session, user: User, reminder_id: str) -> Reminder:
    r = db.get(Reminder, reminder_id)
    if r is None:
        raise NotFound("Reminder not found")
    owned_action(db, user, r.action_id)
    return r
