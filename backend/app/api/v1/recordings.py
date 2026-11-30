import hashlib

from fastapi import APIRouter, BackgroundTasks, Depends, File, Form, Response, UploadFile
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.core.database import get_db
from app.core.errors import AppError, Conflict, Forbidden
from app.core.ratelimit import limit_upload
from app.integrations.storage import get_storage
from app.models import Call, Recording, User
from app.models.enums import InteractionType, RecordingStatus
from app.repositories.scoped import owned_call, owned_recording
from app.schemas.api import AnalyzeIn, ProcessOut, RecordingOut
from app.security.deps import current_user
from app.services import processing
from app.services.audio import AudioValidationError, inspect_audio
from app.services.deletion import delete_recording

router = APIRouter(prefix="/recordings", tags=["recordings"])


async def _read_limited(file: UploadFile, limit: int) -> bytes:
    chunks, size = [], 0
    while chunk := await file.read(1024 * 1024):
        size += len(chunk)
        if size > limit:
            raise AppError(f"Recording is larger than {limit // (1024 * 1024)} MB", code="file_too_large", status_code=413)
        chunks.append(chunk)
    return b"".join(chunks)


@router.post("/upload", response_model=RecordingOut, status_code=201)
async def upload(
    file: UploadFile = File(...),
    call_id: str = Form(..., max_length=36),
    recording_id: str | None = Form(None, max_length=36),
    checksum_sha256: str | None = Form(None, min_length=64, max_length=64),
    duration_ms: int | None = Form(None, ge=0),
    user: User = Depends(current_user),
    db: Session = Depends(get_db),
):
    if not user.cloud_processing_enabled:
        raise Forbidden("Cloud processing is turned off for this account. Enable it in the app's privacy settings first.", code="cloud_disabled")
    limit_upload(user.id)
    call = owned_call(db, user, call_id)
    data = await _read_limited(file, get_settings().max_upload_mb * 1024 * 1024)
    digest = hashlib.sha256(data).hexdigest()
    if checksum_sha256 and checksum_sha256.lower() != digest:
        raise AppError("Upload was corrupted in transit (checksum mismatch). Please retry.", code="checksum_mismatch", status_code=422)

    existing = db.scalar(select(Recording).where(Recording.user_id == user.id, Recording.checksum == digest))
    if existing:
        # Same file again (app reinstalled, call re-created, or the server lost the audio). Attach the
        # existing recording to THIS call — the one the app is going to watch — and restore missing audio.
        # (Previously a 409 pointed the app at the old call, so the new call was never analysed.)
        if not existing.cloud_storage_key or not get_storage().exists(existing.cloud_storage_key):
            info = inspect_audio(data)
            key = f"{user.id}/{existing.id}.{info.format}"
            get_storage().put(key, data, info.content_type)
            existing.cloud_storage_key = key
        if existing.call_id != call.id:
            old = db.get(Call, existing.call_id) if existing.call_id else None
            if old is not None and old.recording_id == existing.id:
                old.recording_id = None
            existing.call_id = call.id
            call.recording_id = existing.id
        existing.processing_status = RecordingStatus.uploaded
        db.commit()
        return existing
    try:
        info = inspect_audio(data)
    except AudioValidationError as e:
        raise AppError(e.message, code=e.code, status_code=415) from e

    rec = Recording(user_id=user.id, call_id=call.id, file_name=(file.filename or "recording")[:300], format=info.format,
                    duration_ms=info.duration_ms or duration_ms, file_size=len(data), checksum=digest, processing_status=RecordingStatus.uploaded)
    if recording_id:
        if db.get(Recording, recording_id) is not None:
            raise Conflict("Recording id already used", code="duplicate_id")
        rec.id = recording_id
    db.add(rec)
    db.flush()
    key = f"{user.id}/{rec.id}.{info.format}"
    get_storage().put(key, data, info.content_type)
    rec.cloud_storage_key = key
    call.recording_id = rec.id
    if call.customer_id:
        from app.models import Interaction
        db.add(Interaction(customer_id=call.customer_id, call_id=call.id, interaction_type=InteractionType.recording_imported,
                           description=f"Recording uploaded for analysis ({rec.file_name})", interaction_date=call.start_time, source="upload"))
    try:
        db.commit()
    except IntegrityError as e:  # race on the unique (user, checksum)
        db.rollback()
        get_storage().delete(key)
        raise Conflict("This recording was already uploaded", code="duplicate_recording") from e
    return rec


@router.get("", response_model=list[RecordingOut])
def list_recordings(user: User = Depends(current_user), db: Session = Depends(get_db)):
    return db.scalars(select(Recording).where(Recording.user_id == user.id).order_by(Recording.created_at.desc())).all()


@router.get("/{recording_id}", response_model=RecordingOut)
def get_recording(recording_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    return owned_recording(db, user, recording_id)


@router.post("/{recording_id}/process", response_model=ProcessOut, status_code=202)
def process(recording_id: str, background: BackgroundTasks, body: AnalyzeIn | None = None, user: User = Depends(current_user), db: Session = Depends(get_db)):
    rec = owned_recording(db, user, recording_id)
    if not user.cloud_processing_enabled:
        raise Forbidden("Cloud processing is turned off for this account", code="cloud_disabled")
    if rec.call_id is None:
        raise AppError("Recording is not linked to a call", code="no_call", status_code=409)
    if rec.cloud_storage_key is None or not get_storage().exists(rec.cloud_storage_key):
        rec.cloud_storage_key = None
        db.commit()
        raise AppError("The audio for this recording is no longer stored — upload it again", code="audio_expired", status_code=410)
    call = owned_call(db, user, rec.call_id)
    from_stage = body.from_stage if body else None
    from app.models.enums import ProcessingStatus
    if processing.is_running(db, call) and not from_stage:
        return ProcessOut(call_id=call.id, status=call.processing_status)
    processing.enqueue(db, call, from_stage, background)
    return ProcessOut(call_id=call.id, status=ProcessingStatus.queued)


@router.delete("/{recording_id}", status_code=204)
def remove_recording(recording_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    delete_recording(db, owned_recording(db, user, recording_id))
    return Response(status_code=204)
