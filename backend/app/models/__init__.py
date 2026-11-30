"""SQLAlchemy models. Every user-owned row carries user_id (directly or via its customer/call)."""
import uuid
from datetime import date, datetime

from sqlalchemy import Boolean, Date, Enum, Float, ForeignKey, Index, Integer, String, Text, UniqueConstraint, text
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.database import Base, JsonType, UTCDateTime, utcnow
from app.models.enums import (
    ActionPriority,
    ActionSourceType,
    ActionStatus,
    ActionType,
    BuyingIntent,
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
    Sentiment,
    StageStatus,
)


def _id() -> str:
    return str(uuid.uuid4())


def E(enum_cls):  # portable enum: VARCHAR + CHECK constraint
    return Enum(enum_cls, native_enum=False, validate_strings=True, length=32, values_callable=lambda e: [m.value for m in e])


class User(Base):
    __tablename__ = "users"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    email: Mapped[str] = mapped_column(String(320), unique=True, index=True)
    name: Mapped[str] = mapped_column(String(200), default="")
    password_hash: Mapped[str] = mapped_column(String(255))
    timezone: Mapped[str] = mapped_column(String(64), default="Asia/Kolkata")
    working_hours: Mapped[dict] = mapped_column(JsonType, default=lambda: {"start": "09:30", "end": "18:30", "days": [1, 2, 3, 4, 5, 6]})
    preferences: Mapped[dict] = mapped_column(JsonType, default=dict)
    cloud_processing_enabled: Mapped[bool] = mapped_column(Boolean, default=False)
    recording_retention_days: Mapped[int | None] = mapped_column(Integer, nullable=True)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class RefreshToken(Base):
    __tablename__ = "refresh_tokens"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    token_hash: Mapped[str] = mapped_column(String(64), unique=True)
    expires_at: Mapped[datetime] = mapped_column(UTCDateTime)
    revoked_at: Mapped[datetime | None] = mapped_column(UTCDateTime, nullable=True)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class Customer(Base):
    __tablename__ = "customers"
    __table_args__ = (
        Index("ix_customers_user_phone", "user_id", "phone_normalized"),
        Index("ix_customers_user_status", "user_id", "status"),
        Index("ix_customers_user_name", "user_id", "name"),
    )
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
    name: Mapped[str] = mapped_column(String(200))
    phone_number: Mapped[str | None] = mapped_column(String(40))
    phone_normalized: Mapped[str | None] = mapped_column(String(20))
    email: Mapped[str | None] = mapped_column(String(320))
    company: Mapped[str | None] = mapped_column(String(200))
    address: Mapped[str | None] = mapped_column(Text)
    location: Mapped[str | None] = mapped_column(String(200))
    customer_type: Mapped[str | None] = mapped_column(String(100))
    status: Mapped[CustomerStatus] = mapped_column(E(CustomerStatus), default=CustomerStatus.new)
    products_of_interest: Mapped[list] = mapped_column(JsonType, default=list)
    budget: Mapped[str | None] = mapped_column(String(200))
    purchase_timeline: Mapped[str | None] = mapped_column(String(200))
    notes: Mapped[str | None] = mapped_column(Text)
    last_interaction_at: Mapped[datetime | None] = mapped_column(UTCDateTime)
    next_follow_up_at: Mapped[datetime | None] = mapped_column(UTCDateTime)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow, onupdate=utcnow)


class Call(Base):
    __tablename__ = "calls"
    __table_args__ = (
        Index("ix_calls_user_start", "user_id", "start_time"),
        Index("ix_calls_user_customer", "user_id", "customer_id"),
        Index("ix_calls_user_phone", "user_id", "phone_normalized"),
    )
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
    customer_id: Mapped[str | None] = mapped_column(ForeignKey("customers.id", ondelete="CASCADE"), nullable=True)
    phone_number: Mapped[str | None] = mapped_column(String(40))
    phone_normalized: Mapped[str | None] = mapped_column(String(20))
    call_type: Mapped[CallType] = mapped_column(E(CallType), default=CallType.unknown)
    call_status: Mapped[CallStatus] = mapped_column(E(CallStatus), default=CallStatus.unknown)
    start_time: Mapped[datetime] = mapped_column(UTCDateTime)
    end_time: Mapped[datetime | None] = mapped_column(UTCDateTime)
    duration_sec: Mapped[int | None] = mapped_column(Integer)
    source: Mapped[CallSource] = mapped_column(E(CallSource), default=CallSource.manual)
    recording_id: Mapped[str | None] = mapped_column(String(36))
    processing_status: Mapped[ProcessingStatus] = mapped_column(E(ProcessingStatus), default=ProcessingStatus.none)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)

    customer: Mapped[Customer | None] = relationship()


class Recording(Base):
    __tablename__ = "recordings"
    __table_args__ = (UniqueConstraint("user_id", "checksum", name="uq_recordings_user_checksum"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    call_id: Mapped[str | None] = mapped_column(ForeignKey("calls.id", ondelete="CASCADE"), index=True)
    local_uri: Mapped[str | None] = mapped_column(Text)
    cloud_storage_key: Mapped[str | None] = mapped_column(String(300))
    file_name: Mapped[str] = mapped_column(String(300))
    format: Mapped[str] = mapped_column(String(16))
    duration_ms: Mapped[int | None] = mapped_column(Integer)
    file_size: Mapped[int] = mapped_column(Integer)
    checksum: Mapped[str] = mapped_column(String(64))
    processing_status: Mapped[RecordingStatus] = mapped_column(E(RecordingStatus), default=RecordingStatus.uploaded)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class Transcript(Base):
    __tablename__ = "transcripts"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    call_id: Mapped[str] = mapped_column(ForeignKey("calls.id", ondelete="CASCADE"), unique=True)
    full_text: Mapped[str] = mapped_column(Text)
    language: Mapped[str | None] = mapped_column(String(16))
    provider: Mapped[str] = mapped_column(String(32))
    diarized: Mapped[bool] = mapped_column(Boolean, default=False)
    segments: Mapped[list] = mapped_column(JsonType)
    speaker_labels: Mapped[dict] = mapped_column(JsonType, default=dict)
    edited_by_user: Mapped[bool] = mapped_column(Boolean, default=False)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow, onupdate=utcnow)


class CallAnalysis(Base):
    __tablename__ = "call_analyses"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    call_id: Mapped[str] = mapped_column(ForeignKey("calls.id", ondelete="CASCADE"), unique=True)
    summary: Mapped[str] = mapped_column(Text)
    discussion_points: Mapped[list] = mapped_column(JsonType, default=list)
    requirements: Mapped[list] = mapped_column(JsonType, default=list)
    objections: Mapped[list] = mapped_column(JsonType, default=list)
    buying_signals: Mapped[list] = mapped_column(JsonType, default=list)
    sentiment: Mapped[Sentiment] = mapped_column(E(Sentiment), default=Sentiment.unknown)
    buying_intent: Mapped[BuyingIntent] = mapped_column(E(BuyingIntent), default=BuyingIntent.unclear)
    commitments: Mapped[list] = mapped_column(JsonType, default=list)
    call_outcome: Mapped[str | None] = mapped_column(Text)
    structured_output: Mapped[dict] = mapped_column(JsonType, default=dict)
    model: Mapped[str | None] = mapped_column(String(64))
    prompt_version: Mapped[str | None] = mapped_column(String(16))
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class ExtractedFact(Base):
    __tablename__ = "extracted_facts"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    call_id: Mapped[str] = mapped_column(ForeignKey("calls.id", ondelete="CASCADE"), index=True)
    extraction_type: Mapped[str] = mapped_column(String(32))
    value: Mapped[str] = mapped_column(Text)
    segment_ids: Mapped[list] = mapped_column(JsonType, default=list)
    start_sec: Mapped[float | None] = mapped_column(Float)
    end_sec: Mapped[float | None] = mapped_column(Float)
    confidence: Mapped[float] = mapped_column(Float)
    grounded: Mapped[bool] = mapped_column(Boolean, default=True)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class Interaction(Base):
    __tablename__ = "interactions"
    __table_args__ = (Index("ix_interactions_customer_date", "customer_id", "interaction_date"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    customer_id: Mapped[str] = mapped_column(ForeignKey("customers.id", ondelete="CASCADE"))
    call_id: Mapped[str | None] = mapped_column(ForeignKey("calls.id", ondelete="CASCADE"), nullable=True)
    interaction_type: Mapped[InteractionType] = mapped_column(E(InteractionType))
    description: Mapped[str] = mapped_column(Text)
    interaction_date: Mapped[datetime] = mapped_column(UTCDateTime)
    source: Mapped[str] = mapped_column(String(32))
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class CustomerMemory(Base):
    __tablename__ = "customer_memories"
    __table_args__ = (Index("ix_memory_customer_key", "customer_id", "value_key"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    customer_id: Mapped[str] = mapped_column(ForeignKey("customers.id", ondelete="CASCADE"))
    fact: Mapped[str] = mapped_column(Text)
    category: Mapped[str] = mapped_column(String(32))
    value_key: Mapped[str | None] = mapped_column(String(200))
    normalized_value: Mapped[str | None] = mapped_column(Text)
    source_interaction_id: Mapped[str | None] = mapped_column(ForeignKey("interactions.id", ondelete="SET NULL"), nullable=True)
    source_call_id: Mapped[str | None] = mapped_column(ForeignKey("calls.id", ondelete="SET NULL"), nullable=True)
    source_segment_ids: Mapped[list] = mapped_column(JsonType, default=list)
    confidence: Mapped[float] = mapped_column(Float)
    validity_status: Mapped[MemoryValidity] = mapped_column(E(MemoryValidity), default=MemoryValidity.active)
    conflicts_with_id: Mapped[str | None] = mapped_column(String(36))
    observed_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow, onupdate=utcnow)


class Action(Base):
    __tablename__ = "actions"
    __table_args__ = (
        Index("ix_actions_user_status", "user_id", "status"),
        Index("ix_actions_customer", "customer_id"),
        # At most one OPEN action per customer+dedupe key.
        Index("uq_actions_open_dedupe", "customer_id", "dedupe_key", unique=True,
              postgresql_where=text("status IN ('suggested','accepted','scheduled','snoozed')"),
              sqlite_where=text("status IN ('suggested','accepted','scheduled','snoozed')")),
    )
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
    customer_id: Mapped[str] = mapped_column(ForeignKey("customers.id", ondelete="CASCADE"))
    call_id: Mapped[str | None] = mapped_column(ForeignKey("calls.id", ondelete="SET NULL"), nullable=True, index=True)
    title: Mapped[str] = mapped_column(String(300))
    description: Mapped[str | None] = mapped_column(Text)
    reason: Mapped[str | None] = mapped_column(Text)
    priority: Mapped[ActionPriority] = mapped_column(E(ActionPriority), default=ActionPriority.medium)
    action_type: Mapped[ActionType] = mapped_column(E(ActionType), default=ActionType.other)
    source_type: Mapped[ActionSourceType] = mapped_column(E(ActionSourceType))
    due_date: Mapped[date | None] = mapped_column(Date)
    due_time: Mapped[str | None] = mapped_column(String(5))
    date_phrase: Mapped[str | None] = mapped_column(String(200))
    date_ambiguous: Mapped[bool] = mapped_column(Boolean, default=False)
    suggested_time: Mapped[str | None] = mapped_column(String(64))
    expected_outcome: Mapped[str | None] = mapped_column(Text)
    confidence: Mapped[float] = mapped_column(Float, default=0.0)
    status: Mapped[ActionStatus] = mapped_column(E(ActionStatus), default=ActionStatus.suggested)
    requires_approval: Mapped[bool] = mapped_column(Boolean, default=True)
    dedupe_key: Mapped[str] = mapped_column(String(200))
    evidence_segment_ids: Mapped[list] = mapped_column(JsonType, default=list)
    snoozed_until: Mapped[datetime | None] = mapped_column(UTCDateTime)
    completed_at: Mapped[datetime | None] = mapped_column(UTCDateTime)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow, onupdate=utcnow)


class Reminder(Base):
    __tablename__ = "reminders"
    __table_args__ = (
        Index("uq_reminders_active_action", "action_id", unique=True,
              postgresql_where=text("status IN ('scheduled','snoozed')"), sqlite_where=text("status IN ('scheduled','snoozed')")),
    )
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    action_id: Mapped[str] = mapped_column(ForeignKey("actions.id", ondelete="CASCADE"), index=True)
    calendar_event_id: Mapped[str | None] = mapped_column(String(200))
    reminder_time: Mapped[datetime] = mapped_column(UTCDateTime)
    local_date_time: Mapped[str] = mapped_column(String(19))
    zone_id: Mapped[str] = mapped_column(String(64))
    all_day: Mapped[bool] = mapped_column(Boolean, default=False)
    status: Mapped[ReminderStatus] = mapped_column(E(ReminderStatus), default=ReminderStatus.scheduled)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class AIFeedback(Base):
    __tablename__ = "ai_feedback"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    action_id: Mapped[str] = mapped_column(ForeignKey("actions.id", ondelete="CASCADE"), index=True)
    feedback_type: Mapped[FeedbackType] = mapped_column(E(FeedbackType))
    user_comment: Mapped[str | None] = mapped_column(Text)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class Draft(Base):
    __tablename__ = "drafts"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    call_id: Mapped[str] = mapped_column(ForeignKey("calls.id", ondelete="CASCADE"), index=True)
    customer_id: Mapped[str | None] = mapped_column(ForeignKey("customers.id", ondelete="CASCADE"), nullable=True)
    kind: Mapped[str] = mapped_column(String(32))
    subject: Mapped[str | None] = mapped_column(String(300))
    body: Mapped[str] = mapped_column(Text)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)


class PipelineStageRun(Base):
    __tablename__ = "pipeline_stage_runs"
    __table_args__ = (UniqueConstraint("call_id", "stage", name="uq_stage_call"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=_id)
    call_id: Mapped[str] = mapped_column(ForeignKey("calls.id", ondelete="CASCADE"), index=True)
    stage: Mapped[str] = mapped_column(String(32))
    status: Mapped[StageStatus] = mapped_column(E(StageStatus), default=StageStatus.pending)
    attempts: Mapped[int] = mapped_column(Integer, default=0)
    started_at: Mapped[datetime | None] = mapped_column(UTCDateTime)
    finished_at: Mapped[datetime | None] = mapped_column(UTCDateTime)
    error_code: Mapped[str | None] = mapped_column(String(64))
    error_message: Mapped[str | None] = mapped_column(Text)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utcnow)
