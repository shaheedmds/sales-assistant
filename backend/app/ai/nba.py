"""Next Best Action post-processing. The LLM proposes actions; this module decides what is kept,
when it's due, and how important it is — with explicit, documented rules (no arbitrary priorities).

Priority rules (first match wins):
  CRITICAL  explicit commitment (either side) due today/tomorrow, OR overdue commitment
  HIGH      explicit commitment with any date, OR buying intent high and due within 3 days,
            OR customer commitment without a date
  MEDIUM    salesperson commitment without a date, OR AI suggestion with a date, OR intent medium/high
  LOW       everything else (AI suggestion, no date, intent low/unclear)
Then one adjustment from feedback: if the user rejected ≥70% of at least 5 past suggestions of the same
action type, AI suggestions of that type drop one level (and the reason says so). That is the only way
feedback changes recommendations — there is no model training.
"""
import re
from dataclasses import dataclass
from datetime import date, datetime

from app.ai.dates import ResolvedDate, resolve
from app.ai.schemas import ActionOut
from app.models.enums import ActionPriority, ActionSourceType

ORDER = [ActionPriority.critical, ActionPriority.high, ActionPriority.medium, ActionPriority.low]
_STOP = {"the", "a", "an", "to", "for", "and", "of", "on", "with", "about", "after", "before", "send", "share", "call", "follow", "up", "customer"}


def dedupe_key(action_type: str, title: str) -> str:
    """Must match the Android client (ActionRepositoryImpl.dedupeKey)."""
    words = re.sub(r"[^a-z0-9 ]", "", title.lower()).split(" ")
    return action_type.lower() + ":" + "-".join(sorted(w for w in words if len(w) > 2)[:6])


def _content_words(title: str) -> set[str]:
    return {w for w in re.sub(r"[^a-z0-9 ]", " ", title.lower()).split() if len(w) > 2 and w not in _STOP}


def is_duplicate(action_type: str, title: str, existing: list[tuple[str, str]]) -> bool:
    """Exact key match, or same type with ≥60% word overlap ("Send quotation" vs "Send the quotation today")."""
    key = dedupe_key(action_type, title)
    words = _content_words(title)
    for etype, etitle in existing:
        if dedupe_key(etype, etitle) == key:
            return True
        if etype == action_type and words:
            other = _content_words(etitle)
            if other and len(words & other) / min(len(words), len(other)) >= 0.6:
                return True
    return False


@dataclass
class FeedbackStats:
    total: int
    rejected: int

    @property
    def mostly_rejected(self) -> bool:
        return self.total >= 5 and self.rejected / self.total >= 0.7


@dataclass
class FinalAction:
    title: str
    description: str | None
    reason: str
    action_type: str
    source_type: ActionSourceType
    due_date: date | None
    due_time: str | None
    date_phrase: str | None
    date_ambiguous: bool
    priority: ActionPriority
    expected_outcome: str | None
    confidence: float
    evidence_segment_ids: list[int]
    dedupe_key: str


def compute_priority(source: ActionSourceType, resolved: ResolvedDate, today: date, intent: str) -> ActionPriority:
    explicit = source in (ActionSourceType.customer_commitment, ActionSourceType.salesperson_commitment)
    d = resolved.date
    days = (d - today).days if d else None
    if explicit and days is not None and days <= 1:
        return ActionPriority.critical
    if explicit and d is not None:
        return ActionPriority.high
    if intent == "high" and days is not None and days <= 3:
        return ActionPriority.high
    if source == ActionSourceType.customer_commitment:
        return ActionPriority.high
    if source == ActionSourceType.salesperson_commitment or d is not None or intent in ("high", "medium"):
        return ActionPriority.medium
    return ActionPriority.low


def finalize(proposed: list[ActionOut], *, call_local_start: datetime, intent: str, valid_segment_ids: set[int],
             open_actions: list[tuple[str, str]], feedback: dict[str, FeedbackStats], max_suggestions: int = 2) -> list[FinalAction]:
    today = call_local_start.date()
    taken = list(open_actions)
    out: list[FinalAction] = []
    suggestions = 0
    # Commitments first, then suggestions — explicit commitments take precedence.
    for a in sorted(proposed, key=lambda x: x.source_type == "ai_suggestion"):
        source = ActionSourceType(a.source_type)
        if source == ActionSourceType.ai_suggestion:
            if suggestions >= max_suggestions:
                continue
        title = a.title.strip()[:300]
        if not title or is_duplicate(a.action_type, title, taken):
            continue
        evidence = [i for i in a.evidence_segment_ids if i in valid_segment_ids]
        if source != ActionSourceType.ai_suggestion and not evidence:
            # A "commitment" with no evidence in the transcript is not a commitment.
            source = ActionSourceType.ai_suggestion
            if suggestions >= max_suggestions:
                continue
        resolved = resolve(a.date_phrase_english, call_local_start)
        if resolved.date is not None and resolved.date < today:
            resolved = ResolvedDate(None, None, True, "resolved to a past date")
        priority = compute_priority(source, resolved, today, intent)
        reason = a.reason.strip()
        stats = feedback.get(a.action_type)
        if source == ActionSourceType.ai_suggestion and stats and stats.mostly_rejected:
            priority = ORDER[min(ORDER.index(priority) + 1, len(ORDER) - 1)]
            reason += " (Lower priority: you usually dismiss this kind of suggestion.)"
        out.append(FinalAction(
            title=title, description=a.description, reason=reason, action_type=a.action_type, source_type=source,
            due_date=resolved.date, due_time=resolved.time.strftime("%H:%M") if resolved.time else None,
            date_phrase=a.date_phrase_english, date_ambiguous=bool(a.date_phrase_english) and resolved.ambiguous,
            priority=priority, expected_outcome=a.expected_outcome, confidence=max(0.0, min(1.0, a.confidence)),
            evidence_segment_ids=evidence, dedupe_key=dedupe_key(a.action_type, title),
        ))
        taken.append((a.action_type, title))
        if source == ActionSourceType.ai_suggestion:
            suggestions += 1
    out.sort(key=lambda f: (ORDER.index(f.priority), f.due_date or date.max))
    return out
