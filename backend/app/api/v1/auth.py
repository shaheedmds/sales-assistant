from fastapi import APIRouter, Depends, Request, Response
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.database import get_db
from app.core.errors import Conflict, Unauthorized
from app.core.ratelimit import limit_auth
from app.models import Action, Call, CallAnalysis, Customer, CustomerMemory, Interaction, Transcript, User
from app.schemas.api import LoginIn, RefreshIn, RegisterIn, TokenPair, UserOut, UserUpdate
from app.security.deps import current_user
from app.security.passwords import hash_password, verify_password
from app.security.tokens import create_access_token, issue_refresh_token, revoke_refresh_token, rotate_refresh_token
from app.services.deletion import delete_account

router = APIRouter(tags=["auth"])


def _pair(db: Session, user: User, refresh: str | None = None) -> TokenPair:
    refresh = refresh or issue_refresh_token(db, user)
    db.commit()
    return TokenPair(access_token=create_access_token(user.id), refresh_token=refresh, expires_in=get_settings().access_token_minutes * 60)


@router.post("/auth/register", response_model=TokenPair, status_code=201, dependencies=[Depends(limit_auth)])
def register(body: RegisterIn, db: Session = Depends(get_db)):
    email = body.email.lower()
    if db.scalar(select(User).where(User.email == email)):
        raise Conflict("An account with this email already exists", code="email_taken")
    user = User(email=email, name=body.name, password_hash=hash_password(body.password), timezone=body.timezone)
    db.add(user)
    db.flush()
    return _pair(db, user)


@router.post("/auth/login", response_model=TokenPair, dependencies=[Depends(limit_auth)])
def login(body: LoginIn, db: Session = Depends(get_db)):
    user = db.scalar(select(User).where(User.email == body.email.lower()))
    if user is None or not verify_password(body.password, user.password_hash):
        raise Unauthorized("Wrong email or password", code="invalid_credentials")
    return _pair(db, user)


@router.post("/auth/refresh", response_model=TokenPair, dependencies=[Depends(limit_auth)])
def refresh(body: RefreshIn, db: Session = Depends(get_db)):
    user, new_refresh = rotate_refresh_token(db, body.refresh_token)
    return _pair(db, user, new_refresh)


@router.post("/auth/logout", status_code=204)
def logout(body: RefreshIn, db: Session = Depends(get_db)):
    revoke_refresh_token(db, body.refresh_token)
    db.commit()
    return Response(status_code=204)


@router.get("/me", response_model=UserOut, tags=["account"])
def me(user: User = Depends(current_user)):
    return user


@router.put("/me", response_model=UserOut, tags=["account"])
def update_me(body: UserUpdate, user: User = Depends(current_user), db: Session = Depends(get_db)):
    data = body.model_dump(exclude_unset=True)
    if "working_hours" in data and data["working_hours"] is not None:
        user.working_hours = data.pop("working_hours")
    if "ai_language" in data:
        user.preferences = {**(user.preferences or {}), "ai_language": data.pop("ai_language")}
    if "recording_retention_days" in data:
        days = data.pop("recording_retention_days")
        user.recording_retention_days = days or None
    for k, v in data.items():
        if v is not None:
            setattr(user, k, v)
    db.commit()
    return user


@router.delete("/me", status_code=204, tags=["account"])
def delete_me(user: User = Depends(current_user), db: Session = Depends(get_db)):
    delete_account(db, db.merge(user))
    return Response(status_code=204)


@router.get("/me/export", tags=["account"])
def export(request: Request, user: User = Depends(current_user), db: Session = Depends(get_db)):
    """Everything we store about the user except raw audio, as JSON."""
    customers = db.scalars(select(Customer).where(Customer.user_id == user.id)).all()
    calls = db.scalars(select(Call).where(Call.user_id == user.id)).all()
    call_ids = [c.id for c in calls]
    def rows(model, attr, ids):
        return [ {k: v for k, v in r.__dict__.items() if not k.startswith("_")} for r in db.scalars(select(model).where(attr.in_(ids))).all()]
    cust_ids = [c.id for c in customers]
    return {
        "user": UserOut.model_validate(user).model_dump(mode="json"),
        "customers": [{k: v for k, v in c.__dict__.items() if not k.startswith("_")} for c in customers],
        "calls": [{k: v for k, v in c.__dict__.items() if not k.startswith("_")} for c in calls],
        "transcripts": rows(Transcript, Transcript.call_id, call_ids),
        "analyses": rows(CallAnalysis, CallAnalysis.call_id, call_ids),
        "memory": rows(CustomerMemory, CustomerMemory.customer_id, cust_ids),
        "interactions": rows(Interaction, Interaction.customer_id, cust_ids),
        "actions": [{k: v for k, v in a.__dict__.items() if not k.startswith("_")} for a in db.scalars(select(Action).where(Action.user_id == user.id)).all()],
    }
