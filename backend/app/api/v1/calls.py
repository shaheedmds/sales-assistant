from datetime import datetime

from fastapi import APIRouter, BackgroundTasks, Depends, Query, Response
from sqlalchemy import or_, select
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.errors import AppError, Forbidden, NotFound
from app.models import Call, CallAnalysis, Customer, Draft, ExtractedFact, Interaction, PipelineStageRun, Recording, Transcript, User
from app.models.enums import CallType, InteractionType, ProcessingStatus
from app.pipeline.runner import STAGES
from app.repositories.scoped import normalize_phone, owned_call, owned_customer
from app.schemas.api import AnalyzeIn, AssociateIn, CallIn, CallOut, DraftOut, PipelineOut, ProcessOut, TranscriptOut, TranscriptUpdate
from app.security.deps import current_user
from app.services import processing

router = APIRouter(prefix="/calls", tags=["calls"])

_CALL_INTERACTION = {CallType.incoming: InteractionType.incoming_call, CallType.outgoing: InteractionType.outgoing_call,
                     CallType.missed: InteractionType.missed_call, CallType.rejected: InteractionType.missed_call}


def _log_call_interaction(db: Session, call: Call) -> None:
    if call.customer_id is None:
        return
    itype = _CALL_INTERACTION.get(call.call_type, InteractionType.incoming_call)
    if db.scalar(select(Interaction).where(Interaction.call_id == call.id, Interaction.interaction_type == itype)):
        return
    db.add(Interaction(customer_id=call.customer_id, call_id=call.id, interaction_type=itype,
                       description=f"{call.call_type.value.capitalize()} call", interaction_date=call.start_time, source=call.source.value))


@router.get("", response_model=list[CallOut])
def list_calls(customer_id: str | None = None, from_: datetime | None = Query(None, alias="from"), to: datetime | None = None,
               type: CallType | None = None, q: str = Query("", max_length=100), limit: int = Query(200, le=1000),
               user: User = Depends(current_user), db: Session = Depends(get_db)):
    stmt = select(Call).where(Call.user_id == user.id)
    if customer_id:
        stmt = stmt.where(Call.customer_id == customer_id)
    if from_:
        stmt = stmt.where(Call.start_time >= from_)
    if to:
        stmt = stmt.where(Call.start_time <= to)
    if type:
        stmt = stmt.where(Call.call_type == type)
    if q:
        digits = normalize_phone(q)
        stmt = stmt.outerjoin(Customer, Customer.id == Call.customer_id).where(
            or_(Customer.name.ilike(f"%{q}%"), Customer.company.ilike(f"%{q}%"), *( [Call.phone_normalized.like(f"%{digits}%")] if digits else [])))
    return db.scalars(stmt.order_by(Call.start_time.desc()).limit(limit)).all()


@router.post("", response_model=CallOut)
def upsert_call(body: CallIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    if body.customer_id:
        owned_customer(db, user, body.customer_id)
    data = body.model_dump(exclude={"id"})
    call = db.get(Call, body.id) if body.id else None
    if call is not None and call.user_id != user.id:
        raise AppError("Invalid id", code="invalid_id", status_code=409)
    if call is None:
        call = Call(id=body.id, user_id=user.id, **data) if body.id else Call(user_id=user.id, **data)
        db.add(call)
    else:
        for k, v in data.items():
            setattr(call, k, v)
    call.phone_normalized = normalize_phone(body.phone_number)
    db.flush()
    _log_call_interaction(db, call)
    db.commit()
    return call


@router.get("/{call_id}", response_model=CallOut)
def get_call(call_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    return owned_call(db, user, call_id)


@router.post("/{call_id}/associate-customer", response_model=CallOut)
def associate(call_id: str, body: AssociateIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    call = owned_call(db, user, call_id)
    owned_customer(db, user, body.customer_id)
    call.customer_id = body.customer_id
    _log_call_interaction(db, call)
    db.commit()
    return call


@router.get("/{call_id}/transcript", response_model=TranscriptOut)
def get_transcript(call_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    owned_call(db, user, call_id)
    t = db.scalar(select(Transcript).where(Transcript.call_id == call_id))
    if t is None:
        raise NotFound("No transcript yet")
    return TranscriptOut(call_id=call_id, full_text=t.full_text, language=t.language, provider=t.provider, diarized=t.diarized,
                         segments=t.segments, speaker_labels=t.speaker_labels or {}, edited_by_user=t.edited_by_user)


@router.put("/{call_id}/transcript", response_model=TranscriptOut)
def correct_transcript(call_id: str, body: TranscriptUpdate, user: User = Depends(current_user), db: Session = Depends(get_db)):
    """User corrections. The original segment IDs/timestamps are kept so evidence links stay valid."""
    owned_call(db, user, call_id)
    t = db.scalar(select(Transcript).where(Transcript.call_id == call_id))
    if t is None:
        raise NotFound("No transcript yet")
    known = {s["id"] for s in t.segments}
    if any(s.id not in known for s in body.segments):
        raise AppError("Segments must keep their original IDs", code="invalid_segments", status_code=422)
    t.segments = [s.model_dump() for s in body.segments]
    t.full_text = "\n".join(s.text for s in body.segments)
    t.speaker_labels = body.speaker_labels
    t.edited_by_user = True
    db.commit()
    return get_transcript(call_id, user, db)


@router.get("/{call_id}/analysis")
def get_analysis(call_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    """Summary + evidence-backed extraction in the shape the app renders (CallAnalysis)."""
    owned_call(db, user, call_id)
    a = db.scalar(select(CallAnalysis).where(CallAnalysis.call_id == call_id))
    if a is None:
        raise NotFound("Not analysed yet")
    ex = (a.structured_output or {}).get("extraction", {})
    return {
        "call_id": call_id, "summary": a.summary, "discussion_points": a.discussion_points or [],
        "requirements": ex.get("requirements", []), "products": ex.get("products", []), "budget": ex.get("budget"),
        "purchase_timeline": ex.get("purchase_timeline"), "decision_maker": ex.get("decision_maker"),
        "objections": ex.get("objections", []), "competitors": ex.get("competitors", []), "questions": ex.get("questions", []),
        "buying_signals": ex.get("buying_signals", []), "risks": ex.get("risks", []), "commitments": a.commitments or [],
        "sentiment": a.sentiment.value, "buying_intent": a.buying_intent.value, "call_outcome": a.call_outcome,
        "model": a.model, "prompt_version": a.prompt_version,
        "facts": [{"type": f.extraction_type, "value": f.value, "segment_ids": f.segment_ids, "start_sec": f.start_sec, "confidence": f.confidence, "grounded": f.grounded}
                  for f in db.scalars(select(ExtractedFact).where(ExtractedFact.call_id == call_id))],
    }


@router.post("/{call_id}/analyze", response_model=ProcessOut, status_code=202)
def analyze(call_id: str, body: AnalyzeIn, background: BackgroundTasks, user: User = Depends(current_user), db: Session = Depends(get_db)):
    call = owned_call(db, user, call_id)
    if not user.cloud_processing_enabled:
        raise Forbidden("Cloud processing is turned off for this account", code="cloud_disabled")
    if body.from_stage and body.from_stage not in STAGES:
        raise AppError(f"from_stage must be one of {STAGES}", code="invalid_stage", status_code=422)
    if db.scalar(select(Recording).where(Recording.call_id == call_id)) is None:
        raise AppError("Upload a recording for this call first", code="no_recording", status_code=409)
    if call.processing_status in (ProcessingStatus.queued, ProcessingStatus.processing) and not body.from_stage:
        return ProcessOut(call_id=call_id, status=call.processing_status)  # already running: don't double-queue
    processing.enqueue(db, call, body.from_stage, background)
    return ProcessOut(call_id=call_id, status=ProcessingStatus.queued)


@router.get("/{call_id}/pipeline", response_model=PipelineOut)
def pipeline(call_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    call = owned_call(db, user, call_id)
    rows = {r.stage: r for r in db.scalars(select(PipelineStageRun).where(PipelineStageRun.call_id == call_id))}
    return PipelineOut(call_id=call_id, processing_status=call.processing_status, stages=[rows[s] for s in STAGES if s in rows])


@router.get("/{call_id}/drafts", response_model=list[DraftOut])
def drafts(call_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    owned_call(db, user, call_id)
    return db.scalars(select(Draft).where(Draft.call_id == call_id)).all()


@router.delete("/{call_id}", status_code=204)
def delete_call(call_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    from app.services.deletion import delete_recording
    call = owned_call(db, user, call_id)
    for rec in db.scalars(select(Recording).where(Recording.call_id == call_id)).all():
        delete_recording(db, rec)
    db.delete(call)
    db.commit()
    return Response(status_code=204)
