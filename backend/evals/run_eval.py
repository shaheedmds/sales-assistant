"""AI evaluation harness.

  python -m evals.run_eval dates            # offline: date resolution accuracy (no API key needed)
  python -m evals.run_eval llm              # uses the configured LLM_PROVIDER (real API calls, costs money)

LLM metrics per conversation (on the synthetic dataset in evals/dataset):
  - commitment recall / precision (owner + keyword match), and date accuracy after deterministic resolution
  - unsupported-fact rate: facts flagged ungrounded or dropped for citing non-existent segments
  - hallucination check: forbidden strings that are NOT in the transcript must not appear in any output
  - intent classification accuracy (allowed label set per item)
Summary quality / recommendation usefulness need human review: the runner writes outputs to evals/out/ for rating.
"""
import json
import sys
from datetime import datetime
from pathlib import Path

from app.ai.dates import resolve
from app.ai.grounding import ground_all
from app.ai.prompts import extraction_prompt, render_transcript, summary_prompt
from app.ai.schemas import ExtractionOutput, SummaryOutput

HERE = Path(__file__).parent


def eval_dates() -> float:
    data = json.loads((HERE / "dataset/dates.json").read_text())
    ref = datetime.fromisoformat(data["reference"])
    ok = 0
    for phrase, exp_date, exp_time in data["cases"]:
        r = resolve(phrase, ref)
        got_d = r.date.isoformat() if r.date else None
        got_t = r.time.strftime("%H:%M") if r.time else None
        good = got_d == exp_date and got_t == exp_time
        ok += good
        print(f"{'✓' if good else '✗'} {phrase!r:38} → {got_d} {got_t or ''} {'(ambiguous)' if r.ambiguous else ''}")
    acc = ok / len(data["cases"])
    print(f"\nDate accuracy: {ok}/{len(data['cases'])} = {acc:.0%}")
    return acc


def eval_llm() -> None:
    from app.ai.factory import get_llm
    llm = get_llm()
    items = json.loads((HERE / "dataset/conversations.json").read_text())["items"]
    out_dir = HERE / "out"; out_dir.mkdir(exist_ok=True)
    totals = {"tp": 0, "fp": 0, "fn": 0, "date_ok": 0, "date_n": 0, "unsupported": 0, "facts": 0, "halluc": 0, "intent_ok": 0, "owner_ok": 0}
    for it in items:
        segs = it["segments"]; by_id = {s["id"]: s for s in segs}
        transcript = render_transcript(segs)
        meta = f"call on {it['call_start_local']} ({it['timezone']})"
        summ = llm.generate_structured(*summary_prompt(transcript, meta), SummaryOutput)
        ex = llm.generate_structured(*extraction_prompt(transcript, meta), ExtractionOutput)
        ref = datetime.fromisoformat(it["call_start_local"])
        exp = it["expected"]
        # facts / grounding
        singles = [f for f in (ex.budget, ex.purchase_timeline, ex.decision_maker) if f]
        all_facts = ex.requirements + ex.products + ex.objections + ex.competitors + ex.questions + ex.buying_signals + ex.risks + singles
        grounded = ground_all(all_facts, by_id)
        totals["facts"] += len(all_facts)
        totals["unsupported"] += len(all_facts) - sum(1 for g in grounded if g.grounded)
        # hallucination
        def values(o):
            if isinstance(o, dict):
                return " ".join(values(v) for v in o.values())
            if isinstance(o, list):
                return " ".join(values(v) for v in o)
            return str(o) if isinstance(o, str) else ""
        blob = (values(summ.model_dump()) + " " + values(ex.model_dump())).lower()  # values only, not JSON keys
        totals["halluc"] += sum(1 for bad in exp["must_not_contain"] if bad in blob and bad not in transcript.lower())
        totals["intent_ok"] += summ.buying_intent in exp["buying_intent"]
        # commitments
        matched = set()
        for e in exp["commitments"]:
            hit = next((i for i, c in enumerate(ex.commitments) if i not in matched and e["keyword"] in c.description.lower()), None)
            if hit is None:
                totals["fn"] += 1
                continue
            matched.add(hit); totals["tp"] += 1
            totals["owner_ok"] += ex.commitments[hit].owner == e["owner"]
            r = resolve(ex.commitments[hit].date_phrase_english, ref)
            totals["date_n"] += 1
            totals["date_ok"] += (r.date.isoformat() if r.date else None) == e["date"] and (r.time.strftime("%H:%M") if r.time else None) == e["time"]
        totals["fp"] += len(ex.commitments) - len(matched)
        (out_dir / f"{it['id']}.json").write_text(json.dumps({"summary": summ.model_dump(), "extraction": ex.model_dump()}, indent=2, ensure_ascii=False))
    p = totals["tp"] / max(1, totals["tp"] + totals["fp"]); r = totals["tp"] / max(1, totals["tp"] + totals["fn"])
    print(json.dumps({
        "model": f"{llm.name}:{llm.model}", "commitment_precision": round(p, 2), "commitment_recall": round(r, 2),
        "commitment_owner_agreement": round(totals["owner_ok"] / max(1, totals["tp"]), 2),
        "segment_refs_in_summaries": sum("[#" in json.loads((out_dir / f"{i['id']}.json").read_text())["summary"]["summary"] for i in items),
        "commitment_date_accuracy": round(totals["date_ok"] / max(1, totals["date_n"]), 2),
        "unsupported_fact_rate": round(totals["unsupported"] / max(1, totals["facts"]), 2),
        "hallucinated_forbidden_terms": totals["halluc"], "intent_accuracy": round(totals["intent_ok"] / len(items), 2),
        "outputs_for_human_review": str(out_dir),
    }, indent=2))


if __name__ == "__main__":
    mode = sys.argv[1] if len(sys.argv) > 1 else "dates"
    eval_dates() if mode == "dates" else eval_llm()
