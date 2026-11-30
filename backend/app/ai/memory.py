"""Customer memory: merges facts from each analysed call into a per-customer fact list.

Deterministic on purpose — memory is long-lived, so we don't let a model rewrite history:
- Each fact gets a `value_key`. Single-valued keys (budget, purchase_timeline, decision_maker) can conflict;
  multi-valued keys (product:<x>, competitor:<x>, requirement:<x>, objection:<x>) accumulate.
- Same key + same value → existing fact is reinforced (confidence up, source kept).
- Same single-valued key + different value → BOTH are marked `conflicting` and linked, so the user sees
  the contradiction instead of the app silently picking one.
- Nothing is ever deleted; the user can resolve a conflict (keep one → the other becomes `superseded`).
"""
import re
from dataclasses import dataclass, field
from datetime import datetime

from app.models.enums import MemoryValidity

SINGLE_VALUED = {"budget", "purchase_timeline", "decision_maker"}


def normalize_value(v: str) -> str:
    v = v.lower().replace("₹", "rs ").replace(",", "")
    v = re.sub(r"\b(approx(imately)?|around|about|roughly|~)\b", "", v)
    return re.sub(r"[^a-z0-9 ]+", " ", re.sub(r"\s+", " ", v)).strip()


def value_key(category: str, value: str) -> str:
    if category in SINGLE_VALUED:
        return category
    return f"{category}:{normalize_value(value)[:120]}"


@dataclass
class NewFact:
    category: str
    value: str
    confidence: float
    segment_ids: list[int]
    grounded: bool = True


@dataclass
class ExistingFact:
    id: str
    category: str
    value_key: str | None
    normalized_value: str | None
    fact: str
    confidence: float
    validity: MemoryValidity
    observed_at: datetime


@dataclass
class MemoryChanges:
    to_insert: list[dict] = field(default_factory=list)
    to_update: list[tuple[str, dict]] = field(default_factory=list)  # (memory_id, fields)
    conflicts: list[tuple[str, str]] = field(default_factory=list)   # (existing_id, new_fact_value)


def merge(existing: list[ExistingFact], new: list[NewFact], call_id: str, observed_at: datetime, min_confidence: float = 0.5) -> MemoryChanges:
    changes = MemoryChanges()
    active = [e for e in existing if e.validity in (MemoryValidity.active, MemoryValidity.conflicting)]
    for f in new:
        # Unsupported or low-confidence facts don't enter long-term memory.
        if not f.grounded or f.confidence < min_confidence:
            continue
        key = value_key(f.category, f.value)
        norm = normalize_value(f.value)
        same_key = [e for e in active if e.value_key == key]
        match = next((e for e in same_key if e.normalized_value == norm), None)
        if match:
            changes.to_update.append((match.id, {"confidence": round(min(1.0, max(match.confidence, f.confidence) + 0.05), 3), "observed_at": observed_at}))
            continue
        row = {"fact": _label(f.category, f.value), "category": f.category, "value_key": key, "normalized_value": norm,
               "source_call_id": call_id, "source_segment_ids": f.segment_ids, "confidence": f.confidence,
               "validity_status": MemoryValidity.active, "observed_at": observed_at}
        if f.category in SINGLE_VALUED and same_key:
            prior = max(same_key, key=lambda e: e.observed_at)
            row["validity_status"] = MemoryValidity.conflicting
            row["conflicts_with_id"] = prior.id
            changes.to_update.append((prior.id, {"validity_status": MemoryValidity.conflicting}))
            changes.conflicts.append((prior.id, f.value))
        changes.to_insert.append(row)
    return changes


_LABELS = {
    "budget": "Budget: {}", "purchase_timeline": "Purchase timeline: {}", "decision_maker": "Decision maker: {}",
    "product": "Interested in {}", "competitor": "Comparing with {}", "requirement": "Requirement: {}", "objection": "Concern: {}",
}


def _label(category: str, value: str) -> str:
    return _LABELS.get(category, "{}").format(value)
