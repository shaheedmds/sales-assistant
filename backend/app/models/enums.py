import enum


class StrEnum(str, enum.Enum):
    def __str__(self) -> str:
        return self.value


class CustomerStatus(StrEnum):
    new = "new"; active = "active"; follow_up = "follow_up"; converted = "converted"; lost = "lost"


class CallType(StrEnum):
    incoming = "incoming"; outgoing = "outgoing"; missed = "missed"; rejected = "rejected"; unknown = "unknown"


class CallStatus(StrEnum):
    answered = "answered"; missed = "missed"; rejected = "rejected"; unknown = "unknown"


class CallSource(StrEnum):
    call_log = "call_log"; screening = "screening"; recording = "recording"; manual = "manual"; demo = "demo"


class ProcessingStatus(StrEnum):
    none = "none"; queued = "queued"; processing = "processing"; needs_input = "needs_input"; completed = "completed"; failed = "failed"


class RecordingStatus(StrEnum):
    uploaded = "uploaded"; processing = "processing"; completed = "completed"; failed = "failed"; expired = "expired"


class StageStatus(StrEnum):
    pending = "pending"; running = "running"; succeeded = "succeeded"; failed = "failed"; needs_input = "needs_input"; skipped = "skipped"


class Sentiment(StrEnum):
    positive = "positive"; neutral = "neutral"; negative = "negative"; mixed = "mixed"; unknown = "unknown"


class BuyingIntent(StrEnum):
    high = "high"; medium = "medium"; low = "low"; unclear = "unclear"


class InteractionType(StrEnum):
    incoming_call = "incoming_call"; outgoing_call = "outgoing_call"; missed_call = "missed_call"
    recording_imported = "recording_imported"; ai_summary = "ai_summary"; note = "note"
    task_created = "task_created"; task_completed = "task_completed"; meeting_scheduled = "meeting_scheduled"


class MemoryValidity(StrEnum):
    active = "active"; superseded = "superseded"; conflicting = "conflicting"; rejected = "rejected"


class ActionPriority(StrEnum):
    critical = "critical"; high = "high"; medium = "medium"; low = "low"


class ActionType(StrEnum):
    call = "call"; send_quote = "send_quote"; meeting = "meeting"; demo = "demo"; message = "message"; email = "email"; task = "task"; other = "other"


class ActionSourceType(StrEnum):
    customer_commitment = "customer_commitment"; salesperson_commitment = "salesperson_commitment"; ai_suggestion = "ai_suggestion"; manual = "manual"


class ActionStatus(StrEnum):
    suggested = "suggested"; accepted = "accepted"; scheduled = "scheduled"; completed = "completed"; dismissed = "dismissed"; snoozed = "snoozed"


OPEN_ACTION_STATUSES = (ActionStatus.suggested, ActionStatus.accepted, ActionStatus.scheduled, ActionStatus.snoozed)


class ReminderStatus(StrEnum):
    scheduled = "scheduled"; fired = "fired"; snoozed = "snoozed"; completed = "completed"; cancelled = "cancelled"


class FeedbackType(StrEnum):
    accepted = "accepted"; rejected = "rejected"; edited = "edited"; completed = "completed"; snoozed = "snoozed"
