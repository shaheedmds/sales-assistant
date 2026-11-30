"""Request/response models for the public API (validated, with explicit length limits)."""
from datetime import date, datetime
from typing import Annotated, Any

from pydantic import BaseModel, ConfigDict, EmailStr, Field, field_validator

from app.models.enums import (
    ActionPriority,
    ActionSourceType,
    ActionStatus,
    ActionType,
    CallSource,
    CallStatus,
    CallType,
    CustomerStatus,
    FeedbackType,
    InteractionType,
    MemoryValidity,
    ProcessingStatus,
    RecordingStatus,
    ReminderStatus,
    StageStatus,
)

Id = Annotated[str, Field(min_length=8, max_length=36, pattern=r"^[A-Za-z0-9\-]+$")]
Short = Annotated[str, Field(max_length=200)]


class ORM(BaseModel):
    model_config = ConfigDict(from_attributes=True)


# ---------------------------------------------------------------- auth
class RegisterIn(BaseModel):
    email: EmailStr
    password: str = Field(min_length=10, max_length=200)
    name: str = Field(default="", max_length=200)
    timezone: str = Field(default="Asia/Kolkata", max_length=64)

    @field_validator("timezone")
    @classmethod
    def _tz(cls, v: str) -> str:
        from zoneinfo import ZoneInfo
        ZoneInfo(v)
        return v


class LoginIn(BaseModel):
    email: EmailStr
    password: str = Field(max_length=200)


class RefreshIn(BaseModel):
    refresh_token: str = Field(min_length=20, max_length=200)


class TokenPair(BaseModel):
    access_token: str
    refresh_token: str
    token_type: str = "bearer"
    expires_in: int


class WorkingHours(BaseModel):
    start: str = Field(pattern=r"^\d{2}:\d{2}$")
    end: str = Field(pattern=r"^\d{2}:\d{2}$")
    days: list[Annotated[int, Field(ge=1, le=7)]]


class UserOut(ORM):
    id: str
    email: str
    name: str
    timezone: str
    working_hours: dict
    cloud_processing_enabled: bool
    recording_retention_days: int | None
    created_at: datetime


class UserUpdate(BaseModel):
    name: str | None = Field(default=None, max_length=200)
    timezone: str | None = Field(default=None, max_length=64)
    working_hours: WorkingHours | None = None
    cloud_processing_enabled: bool | None = None
    recording_retention_days: int | None = Field(default=None, ge=0, le=3650)
    ai_language: str | None = Field(default=None, max_length=16)

    @field_validator("timezone")
    @classmethod
    def _tz(cls, v: str | None) -> str | None:
        if v is not None:
            from zoneinfo import ZoneInfo
            ZoneInfo(v)
        return v


# ---------------------------------------------------------------- customers
class CustomerIn(BaseModel):
    id: Id | None = None
    name: str = Field(min_length=1, max_length=200)
    phone_number: str | None = Field(default=None, max_length=40)
    email: str | None = Field(default=None, max_length=320)
    company: Short | None = None
    address: str | None = Field(default=None, max_length=1000)
    location: Short | None = None
    customer_type: Short | None = None
    status: CustomerStatus = CustomerStatus.new
    products_of_interest: list[Short] = Field(default_factory=list, max_length=50)
    budget: Short | None = None
    purchase_timeline: Short | None = None
    notes: str | None = Field(default=None, max_length=5000)


class CustomerOut(ORM):
    id: str
    name: str
    phone_number: str | None
    email: str | None
    company: str | None
    address: str | None
    location: str | None
    customer_type: str | None
    status: CustomerStatus
    products_of_interest: list[str]
    budget: str | None
    purchase_timeline: str | None
    notes: str | None
    last_interaction_at: datetime | None
    next_follow_up_at: datetime | None
    created_at: datetime
    updated_at: datetime


class InteractionOut(ORM):
    id: str
    customer_id: str
    call_id: str | None
    interaction_type: InteractionType
    description: str
    interaction_date: datetime
    source: str


class MemoryOut(ORM):
    id: str
    customer_id: str
    fact: str
    category: str
    value_key: str | None
    source_call_id: str | None
    source_segment_ids: list[int]
    confidence: float
    validity_status: MemoryValidity
    conflicts_with_id: str | None
    observed_at: datetime


class ResolveConflictIn(BaseModel):
    keep: str = Field(pattern="^(this|other|both)$")


# ---------------------------------------------------------------- calls
class CallIn(BaseModel):
    id: Id | None = None
    customer_id: Id | None = None
    phone_number: str | None = Field(default=None, max_length=40)
    call_type: CallType = CallType.unknown
    call_status: CallStatus = CallStatus.unknown
    start_time: datetime
    end_time: datetime | None = None
    duration_sec: int | None = Field(default=None, ge=0, le=24 * 3600)
    source: CallSource = CallSource.manual

    @field_validator("start_time", "end_time")
    @classmethod
    def _aware(cls, v: datetime | None) -> datetime | None:
        if v is not None and v.tzinfo is None:
            raise ValueError("timestamps must include a timezone offset")
        return v


class CallOut(ORM):
    id: str
    customer_id: str | None
    phone_number: str | None
    call_type: CallType
    call_status: CallStatus
    start_time: datetime
    end_time: datetime | None
    duration_sec: int | None
    source: CallSource
    recording_id: str | None
    processing_status: ProcessingStatus
    created_at: datetime


class AssociateIn(BaseModel):
    customer_id: Id


class SegmentIO(BaseModel):
    id: int = Field(ge=0)
    speaker: str = Field(max_length=32)
    start: float = Field(ge=0)
    end: float = Field(ge=0)
    text: str = Field(max_length=5000)


class TranscriptOut(BaseModel):
    call_id: str
    full_text: str
    language: str | None
    provider: str
    diarized: bool
    segments: list[SegmentIO]
    speaker_labels: dict[str, str]
    edited_by_user: bool


class TranscriptUpdate(BaseModel):
    segments: list[SegmentIO] = Field(max_length=5000)
    speaker_labels: dict[str, str] = Field(default_factory=dict)

    @field_validator("speaker_labels")
    @classmethod
    def _labels(cls, v: dict[str, str]) -> dict[str, str]:
        for role in v.values():
            if role not in ("salesperson", "customer"):
                raise ValueError("speaker role must be 'salesperson' or 'customer'")
        return v


class AnalyzeIn(BaseModel):
    from_stage: str | None = None


class ProcessOut(BaseModel):
    call_id: str
    status: ProcessingStatus


class StageOut(ORM):
    stage: str
    status: StageStatus
    attempts: int
    started_at: datetime | None
    finished_at: datetime | None
    error_code: str | None
    error_message: str | None


class PipelineOut(BaseModel):
    call_id: str
    processing_status: ProcessingStatus
    stages: list[StageOut]


class DraftOut(ORM):
    id: str
    call_id: str
    customer_id: str | None
    kind: str
    subject: str | None
    body: str


# ---------------------------------------------------------------- recordings
class RecordingOut(ORM):
    id: str
    call_id: str | None
    file_name: str
    format: str
    duration_ms: int | None
    file_size: int
    checksum: str
    processing_status: RecordingStatus
    cloud_storage_key: str | None
    created_at: datetime


# ---------------------------------------------------------------- actions
class ActionIn(BaseModel):
    id: Id | None = None
    customer_id: Id
    call_id: Id | None = None
    title: str = Field(min_length=1, max_length=300)
    description: str | None = Field(default=None, max_length=5000)
    reason: str | None = Field(default=None, max_length=2000)
    priority: ActionPriority = ActionPriority.medium
    action_type: ActionType = ActionType.task
    source_type: ActionSourceType = ActionSourceType.manual
    due_date: date | None = None
    due_time: str | None = Field(default=None, pattern=r"^\d{2}:\d{2}$")
    status: ActionStatus = ActionStatus.accepted
    dedupe_key: str | None = Field(default=None, max_length=200)


class ActionUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=300)
    description: str | None = Field(default=None, max_length=5000)
    priority: ActionPriority | None = None
    due_date: date | None = None
    due_time: str | None = Field(default=None, pattern=r"^\d{2}:\d{2}$")
    status: ActionStatus | None = None


class SnoozeIn(BaseModel):
    until: datetime


class FeedbackIn(BaseModel):
    feedback_type: FeedbackType
    user_comment: str | None = Field(default=None, max_length=2000)


class ActionOut(ORM):
    id: str
    customer_id: str
    call_id: str | None
    title: str
    description: str | None
    reason: str | None
    priority: ActionPriority
    action_type: ActionType
    source_type: ActionSourceType
    due_date: date | None
    due_time: str | None
    date_phrase: str | None
    date_ambiguous: bool
    suggested_time: str | None
    expected_outcome: str | None
    confidence: float
    status: ActionStatus
    requires_approval: bool
    dedupe_key: str
    evidence_segment_ids: list[int]
    snoozed_until: datetime | None
    completed_at: datetime | None
    created_at: datetime


# ---------------------------------------------------------------- reminders
class ReminderIn(BaseModel):
    action_id: Id
    local_date_time: str = Field(pattern=r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$")
    zone_id: str | None = Field(default=None, max_length=64)
    all_day: bool = False
    calendar_event_id: str | None = Field(default=None, max_length=200)


class ReminderUpdate(BaseModel):
    local_date_time: str | None = Field(default=None, pattern=r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$")
    all_day: bool | None = None
    status: ReminderStatus | None = None


class ReminderOut(ORM):
    id: str
    action_id: str
    calendar_event_id: str | None
    reminder_time: datetime
    local_date_time: str
    zone_id: str
    all_day: bool
    status: ReminderStatus
    created_at: datetime


class InsightsOut(BaseModel):
    days: int
    calls: int
    connected_calls: int
    missed_calls: int
    total_talk_sec: int
    avg_call_sec: int
    customers_contacted: int
    follow_ups_completed: int
    follow_ups_open: int
    follow_ups_overdue: int
    high_intent_customers: int
    top_objections: list[dict[str, Any]]
    calls_per_day: list[dict[str, Any]]
