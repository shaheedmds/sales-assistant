from datetime import UTC, date, datetime
from zoneinfo import ZoneInfo

from fastapi import APIRouter, Depends, Response
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.ai.nba import dedupe_key, is_duplicate
from app.core.database import get_db, utcnow
from app.core.errors import AppError, Conflict
from app.models import Action, AIFeedback, Interaction, Reminder, User
from app.models.enums import OPEN_ACTION_STATUSES, ActionStatus, FeedbackType, InteractionType, ReminderStatus
from app.repositories.scoped import owned_action, owned_customer, owned_reminder
from app.schemas.api import ActionIn, ActionOut, ActionUpdate, FeedbackIn, ReminderIn, ReminderOut, ReminderUpdate, SnoozeIn
from app.security.deps import current_user

router = APIRouter(tags=["actions"])


def _feedback(db: Session, action: Action, ftype: FeedbackType, comment: str | None = None) -> None:
    db.add(AIFeedback(action_id=action.id, feedback_type=ftype, user_comment=comment))


def _close_reminders(db: Session, action_id: str, status: ReminderStatus) -> None:
    for r in db.scalars(select(Reminder).where(Reminder.action_id == action_id, Reminder.status.in_([ReminderStatus.scheduled, ReminderStatus.snoozed]))):
        r.status = status


@router.get("/actions", response_model=list[ActionOut])
def list_actions(status: ActionStatus | None = None, customer_id: str | None = None, call_id: str | None = None, due_before: date | None = None,
                 open_only: bool = False, user: User = Depends(current_user), db: Session = Depends(get_db)):
    stmt = select(Action).where(Action.user_id == user.id)
    if status:
        stmt = stmt.where(Action.status == status)
    if open_only:
        stmt = stmt.where(Action.status.in_(OPEN_ACTION_STATUSES))
    if customer_id:
        stmt = stmt.where(Action.customer_id == customer_id)
    if call_id:
        stmt = stmt.where(Action.call_id == call_id)
    if due_before:
        stmt = stmt.where(Action.due_date <= due_before)
    return db.scalars(stmt.order_by(Action.created_at.desc()).limit(500)).all()


@router.post("/actions", response_model=ActionOut, status_code=201)
def create_action(body: ActionIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    owned_customer(db, user, body.customer_id)
    if body.id and db.get(Action, body.id) is not None:
        existing = db.get(Action, body.id)
        if existing.user_id != user.id:
            raise Conflict("Invalid id", code="invalid_id")
        return existing
    open_pairs = [(a.action_type.value, a.title) for a in db.scalars(select(Action).where(Action.customer_id == body.customer_id, Action.status.in_(OPEN_ACTION_STATUSES)))]
    if body.status in OPEN_ACTION_STATUSES and is_duplicate(body.action_type.value, body.title, open_pairs):
        raise Conflict("A similar open action already exists for this customer", code="duplicate_action")
    a = Action(user_id=user.id, **body.model_dump(exclude={"id", "dedupe_key"}), dedupe_key=body.dedupe_key or dedupe_key(body.action_type.value, body.title))
    if body.id:
        a.id = body.id
    db.add(a)
    db.add(Interaction(customer_id=a.customer_id, call_id=a.call_id, interaction_type=InteractionType.task_created, description=f"Task: {a.title}",
                       interaction_date=utcnow(), source="user"))
    try:
        db.commit()
    except IntegrityError as e:
        db.rollback()
        raise Conflict("A similar open action already exists for this customer", code="duplicate_action") from e
    return a


@router.put("/actions/{action_id}", response_model=ActionOut)
def update_action(action_id: str, body: ActionUpdate, user: User = Depends(current_user), db: Session = Depends(get_db)):
    a = owned_action(db, user, action_id)
    data = body.model_dump(exclude_unset=True)
    new_status = data.pop("status", None)
    edited = any(getattr(a, k) != v for k, v in data.items())
    for k, v in data.items():
        setattr(a, k, v)
    if edited:
        a.date_ambiguous = False if data.get("due_date") else a.date_ambiguous
        _feedback(db, a, FeedbackType.edited)
    if new_status and new_status != a.status:
        _apply_status(db, a, new_status)
    db.commit()
    return a


def _apply_status(db: Session, a: Action, status: ActionStatus, comment: str | None = None) -> None:
    prev = a.status
    a.status = status
    if status == ActionStatus.accepted and prev == ActionStatus.suggested:
        _feedback(db, a, FeedbackType.accepted)
    elif status == ActionStatus.dismissed:
        _feedback(db, a, FeedbackType.rejected, comment)
        _close_reminders(db, a.id, ReminderStatus.cancelled)
    elif status == ActionStatus.snoozed:
        _feedback(db, a, FeedbackType.snoozed)
    elif status == ActionStatus.completed:
        a.completed_at = utcnow()
        _feedback(db, a, FeedbackType.completed)
        _close_reminders(db, a.id, ReminderStatus.completed)
        db.add(Interaction(customer_id=a.customer_id, call_id=a.call_id, interaction_type=InteractionType.task_completed,
                           description=f"Completed: {a.title}", interaction_date=a.completed_at, source="user"))


@router.post("/actions/{action_id}/accept", response_model=ActionOut)
def accept(action_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    a = owned_action(db, user, action_id)
    if a.status == ActionStatus.suggested:
        _apply_status(db, a, ActionStatus.accepted)
        db.commit()
    return a


@router.post("/actions/{action_id}/dismiss", response_model=ActionOut)
def dismiss(action_id: str, body: FeedbackIn | None = None, user: User = Depends(current_user), db: Session = Depends(get_db)):
    a = owned_action(db, user, action_id)
    _apply_status(db, a, ActionStatus.dismissed, body.user_comment if body else None)
    db.commit()
    return a


@router.post("/actions/{action_id}/snooze", response_model=ActionOut)
def snooze(action_id: str, body: SnoozeIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    a = owned_action(db, user, action_id)
    if body.until.tzinfo is None or body.until <= utcnow():
        raise AppError("Snooze time must be in the future (with timezone)", code="invalid_time", status_code=422)
    a.snoozed_until = body.until
    _apply_status(db, a, ActionStatus.snoozed)
    db.commit()
    return a


@router.post("/actions/{action_id}/complete", response_model=ActionOut)
def complete(action_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    a = owned_action(db, user, action_id)
    if a.status != ActionStatus.completed:
        _apply_status(db, a, ActionStatus.completed)
        db.commit()
    return a


@router.post("/actions/{action_id}/feedback", status_code=204)
def feedback(action_id: str, body: FeedbackIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    a = owned_action(db, user, action_id)
    _feedback(db, a, body.feedback_type, body.user_comment)
    db.commit()
    return Response(status_code=204)


# ------------------------------------------------------------------ reminders
def _to_instant(local: str, zone: str) -> datetime:
    ldt = datetime.fromisoformat(local)
    # zoneinfo handles DST: non-existent times are shifted (fold=0) consistently with the Android side.
    return ldt.replace(tzinfo=ZoneInfo(zone)).astimezone(UTC)


@router.get("/reminders", response_model=list[ReminderOut], tags=["reminders"])
def list_reminders(status: ReminderStatus | None = None, user: User = Depends(current_user), db: Session = Depends(get_db)):
    stmt = select(Reminder).join(Action, Action.id == Reminder.action_id).where(Action.user_id == user.id)
    if status:
        stmt = stmt.where(Reminder.status == status)
    return db.scalars(stmt.order_by(Reminder.reminder_time)).all()


@router.post("/reminders", response_model=ReminderOut, status_code=201, tags=["reminders"])
def create_reminder(body: ReminderIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    a = owned_action(db, user, body.action_id)
    if db.scalar(select(Reminder).where(Reminder.action_id == a.id, Reminder.status.in_([ReminderStatus.scheduled, ReminderStatus.snoozed]))):
        raise Conflict("This action already has an active reminder", code="duplicate_reminder")
    zone = body.zone_id or user.timezone
    try:
        at = _to_instant(body.local_date_time, zone)
    except Exception as e:
        raise AppError("Invalid date/time or time zone", code="invalid_time", status_code=422) from e
    if at < utcnow():
        raise AppError("Reminder time is in the past", code="time_in_past", status_code=422)
    r = Reminder(action_id=a.id, calendar_event_id=body.calendar_event_id, reminder_time=at, local_date_time=body.local_date_time[:16],
                 zone_id=zone, all_day=body.all_day, status=ReminderStatus.scheduled)
    db.add(r)
    if a.status in (ActionStatus.suggested, ActionStatus.accepted):
        if a.status == ActionStatus.suggested:
            _feedback(db, a, FeedbackType.accepted)
        a.status = ActionStatus.scheduled
    try:
        db.commit()
    except IntegrityError as e:
        db.rollback()
        raise Conflict("This action already has an active reminder", code="duplicate_reminder") from e
    return r


@router.put("/reminders/{reminder_id}", response_model=ReminderOut, tags=["reminders"])
def update_reminder(reminder_id: str, body: ReminderUpdate, user: User = Depends(current_user), db: Session = Depends(get_db)):
    r = owned_reminder(db, user, reminder_id)
    if body.local_date_time:
        at = _to_instant(body.local_date_time, r.zone_id)
        if at < utcnow():
            raise AppError("Reminder time is in the past", code="time_in_past", status_code=422)
        r.local_date_time, r.reminder_time = body.local_date_time[:16], at
    if body.all_day is not None:
        r.all_day = body.all_day
    if body.status:
        r.status = body.status
    db.commit()
    return r


@router.delete("/reminders/{reminder_id}", status_code=204, tags=["reminders"])
def delete_reminder(reminder_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    r = owned_reminder(db, user, reminder_id)
    db.delete(r)
    db.commit()
    return Response(status_code=204)
