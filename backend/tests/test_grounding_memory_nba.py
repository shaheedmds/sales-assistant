from datetime import UTC, date, datetime

from app.ai.dates import resolve
from app.ai.grounding import ground, ground_all
from app.ai.memory import ExistingFact, NewFact, merge
from app.ai.nba import FeedbackStats, compute_priority, dedupe_key, finalize, is_duplicate
from app.ai.schemas import ActionOut, FactOut
from app.models.enums import ActionPriority, ActionSourceType, MemoryValidity

SEGS = {0: {"id": 0, "start": 0.0, "end": 5.0, "text": "Our budget is around five lakh rupees."},
        1: {"id": 1, "start": 5.0, "end": 9.0, "text": "We are also comparing with Contoso Office."}}


def test_grounded_fact_has_timestamps():
    g = ground(FactOut(value="₹5 lakh", segment_ids=[0], confidence=0.9), SEGS)
    assert g.grounded and g.start_sec == 0.0 and g.end_sec == 5.0 and g.confidence == 0.9


def test_wrong_number_is_flagged_unverified():
    g = ground(FactOut(value="₹8 lakh", segment_ids=[0], confidence=0.9), SEGS)
    assert not g.grounded and g.confidence == 0.45


def test_name_not_in_cited_text_is_flagged():
    g = ground(FactOut(value="Fabrikam Furniture", segment_ids=[1], confidence=0.8), SEGS)
    assert not g.grounded


def test_fact_citing_missing_segment_is_dropped():
    assert ground(FactOut(value="anything", segment_ids=[42], confidence=1), SEGS) is None
    assert ground_all([FactOut(value="Contoso Office", segment_ids=[1], confidence=1), FactOut(value="contoso office", segment_ids=[1], confidence=1)], SEGS).__len__() == 1


T1, T2 = datetime(2026, 11, 1, tzinfo=UTC), datetime(2026, 11, 20, tzinfo=UTC)


def test_memory_accumulates_across_calls_and_surfaces_conflicts():
    first = merge([], [NewFact("product", "Product A", 0.9, [1])], "call1", T1)
    assert first.to_insert[0]["value_key"] == "product:product a"
    existing = [ExistingFact("m1", "product", "product:product a", "product a", "Interested in Product A", 0.9, MemoryValidity.active, T1),
                ExistingFact("m2", "budget", "budget", "rs 5 lakh", "Budget: ₹5 lakh", 0.85, MemoryValidity.active, T1)]
    ch = merge(existing, [NewFact("product", "Product A", 0.8, [2]), NewFact("competitor", "Competitor B", 0.9, [3]), NewFact("budget", "₹8 lakh", 0.9, [4])], "call3", T2)
    assert ("m1", {"confidence": 0.95, "observed_at": T2}) in ch.to_update            # reinforced, not duplicated
    assert any(r["category"] == "competitor" for r in ch.to_insert)                     # accumulated
    conflict = next(r for r in ch.to_insert if r["category"] == "budget")
    assert conflict["validity_status"] == MemoryValidity.conflicting and conflict["conflicts_with_id"] == "m2"
    assert ("m2", {"validity_status": MemoryValidity.conflicting}) in ch.to_update     # old one flagged too, not overwritten


def test_same_budget_phrased_differently_is_not_a_conflict():
    existing = [ExistingFact("m2", "budget", "budget", "rs 5 lakh", "Budget", 0.85, MemoryValidity.active, T1)]
    ch = merge(existing, [NewFact("budget", "around ₹5 lakh", 0.9, [4])], "c", T2)
    assert not ch.conflicts and not ch.to_insert


def test_unverified_or_low_confidence_facts_stay_out_of_memory():
    ch = merge([], [NewFact("budget", "₹8 lakh", 0.9, [0], grounded=False), NewFact("product", "X", 0.3, [0])], "c", T2)
    assert ch.to_insert == []


def _a(title, type_="call", source="ai_suggestion", phrase=None, ev=(1,), conf=0.8):
    return ActionOut(title=title, description=None, reason="r", action_type=type_, source_type=source, date_phrase_english=phrase,
                     expected_outcome=None, confidence=conf, evidence_segment_ids=list(ev))


CALL = datetime(2026, 11, 25, 11, 0)  # Wednesday


def test_priority_rules():
    today = CALL.date()
    assert compute_priority(ActionSourceType.salesperson_commitment, resolve("this evening", CALL), today, "low") == ActionPriority.critical
    assert compute_priority(ActionSourceType.customer_commitment, resolve("next Monday", CALL), today, "low") == ActionPriority.high
    assert compute_priority(ActionSourceType.customer_commitment, resolve(None, CALL), today, "low") == ActionPriority.high
    assert compute_priority(ActionSourceType.ai_suggestion, resolve("in 2 days", CALL), today, "high") == ActionPriority.high
    assert compute_priority(ActionSourceType.ai_suggestion, resolve(None, CALL), today, "medium") == ActionPriority.medium
    assert compute_priority(ActionSourceType.ai_suggestion, resolve(None, CALL), today, "unclear") == ActionPriority.low


def test_finalize_resolves_dates_dedupes_and_orders():
    out = finalize([
        _a("Check decision", phrase="after two weeks"),
        _a("Send quotation", "send_quote", "salesperson_commitment", "this evening", ev=[3]),
        _a("Send the quotation today", "send_quote", "ai_suggestion"),             # duplicate of the commitment
        _a("Call back about pricing", phrase=None),                               # duplicate of existing open action
        _a("Demo", "demo", "customer_commitment", "Friday at 3 PM", ev=[5]),
    ], call_local_start=CALL, intent="high", valid_segment_ids={1, 3, 5}, open_actions=[("call", "Call back about the pricing")], feedback={})
    titles = [a.title for a in out]
    assert titles == ["Send quotation", "Demo", "Check decision"]
    quote, demo, check = out
    assert quote.priority == ActionPriority.critical and quote.due_date == date(2026, 11, 25) and quote.due_time is None
    assert demo.due_date == date(2026, 11, 27) and demo.due_time == "15:00"
    assert check.due_date == date(2026, 12, 9)


def test_commitment_without_evidence_is_downgraded_and_dates_never_invented():
    out = finalize([_a("Send brochure", "send_quote", "salesperson_commitment", None, ev=[77])], call_local_start=CALL, intent="unclear",
                   valid_segment_ids={1}, open_actions=[], feedback={})
    assert out[0].source_type == ActionSourceType.ai_suggestion
    assert out[0].due_date is None and out[0].due_time is None and not out[0].date_ambiguous


def test_ambiguous_phrase_is_flagged_and_past_dates_dropped():
    out = finalize([_a("Follow up", phrase="next week"), _a("Recap", "email", phrase="yesterday")], call_local_start=CALL, intent="medium",
                   valid_segment_ids={1}, open_actions=[], feedback={})
    by = {a.title: a for a in out}
    assert by["Follow up"].date_ambiguous
    assert by["Recap"].due_date is None and by["Recap"].date_ambiguous


def test_feedback_lowers_frequently_rejected_suggestion_types():
    fb = {"call": FeedbackStats(total=6, rejected=5)}
    out = finalize([_a("Courtesy call", phrase="in 2 days")], call_local_start=CALL, intent="high", valid_segment_ids={1}, open_actions=[], feedback=fb)
    assert out[0].priority == ActionPriority.medium and "usually dismiss" in out[0].reason


def test_suggestion_cap():
    ideas = ["Share case study", "Invite to webinar", "Introduce product specialist", "Send brochure", "Connect on LinkedIn"]
    out = finalize([_a(t, "task") for t in ideas], call_local_start=CALL, intent="low",
                   valid_segment_ids={1}, open_actions=[], feedback={})
    assert len(out) == 2


def test_dedupe_key_matches_android():
    # Same algorithm as ActionRepositoryImpl.dedupeKey on Android.
    assert dedupe_key("send_quote", "Send quotation for 40 workstations!") == "send_quote:for-quotation-send-workstations"
    assert is_duplicate("call", "Call Priya back", [("call", "call priya back")])
