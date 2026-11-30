from collections import Counter
from datetime import timedelta
from zoneinfo import ZoneInfo

from fastapi import APIRouter, Depends, Query
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.core.database import get_db, utcnow
from app.models import Action, Call, CallAnalysis, User
from app.models.enums import OPEN_ACTION_STATUSES, ActionStatus, BuyingIntent, CallType
from app.schemas.api import InsightsOut
from app.security.deps import current_user

router = APIRouter(prefix="/insights", tags=["insights"])


@router.get("/overview", response_model=InsightsOut)
def overview(days: int = Query(30, ge=1, le=365), user: User = Depends(current_user), db: Session = Depends(get_db)):
    """Basic metrics computed from stored data only."""
    tz = ZoneInfo(user.timezone)
    today = utcnow().astimezone(tz).date()
    since = utcnow() - timedelta(days=days)
    calls = db.scalars(select(Call).where(Call.user_id == user.id, Call.start_time >= since)).all()
    connected = [c for c in calls if (c.duration_sec or 0) > 0]
    talk = sum(c.duration_sec or 0 for c in connected)
    actions = db.scalars(select(Action).where(Action.user_id == user.id)).all()
    analyses = db.execute(select(CallAnalysis, Call.customer_id).join(Call, Call.id == CallAnalysis.call_id).where(Call.user_id == user.id, Call.start_time >= since)).all()
    objections = Counter(o["value"].strip().lower() for a, _ in analyses for o in (a.objections or []) if o.get("value"))
    per_day = Counter(c.start_time.astimezone(tz).date() for c in calls)
    return InsightsOut(
        days=days, calls=len(calls), connected_calls=len(connected),
        missed_calls=sum(1 for c in calls if c.call_type in (CallType.missed, CallType.rejected)),
        total_talk_sec=talk, avg_call_sec=talk // len(connected) if connected else 0,
        customers_contacted=len({c.customer_id for c in calls if c.customer_id}),
        follow_ups_completed=sum(1 for a in actions if a.status == ActionStatus.completed and a.completed_at and a.completed_at >= since),
        follow_ups_open=sum(1 for a in actions if a.status in OPEN_ACTION_STATUSES),
        follow_ups_overdue=sum(1 for a in actions if a.status in OPEN_ACTION_STATUSES and a.due_date and a.due_date < today),
        high_intent_customers=len({cid for a, cid in analyses if a.buying_intent == BuyingIntent.high and cid}),
        top_objections=[{"objection": k, "count": v} for k, v in objections.most_common(5)],
        calls_per_day=[{"date": (today - timedelta(days=i)).isoformat(), "calls": per_day.get(today - timedelta(days=i), 0)} for i in range(min(days, 31) - 1, -1, -1)],
    )
