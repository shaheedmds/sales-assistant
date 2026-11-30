"""Evidence checks for extracted facts — detects unsupported (hallucinated) facts.

A fact is kept only if it cites at least one real segment. It is marked `grounded=False` (and its
confidence halved) when the cited segments don't contain its numbers or any of its key words.
"""
import re
from dataclasses import dataclass

from app.ai.schemas import FactOut

_STOP = set("""a an the and or but of to in on at for with by from is are was were be been it this that these those we you they he she i
me my our your their his her them us as if then than so not no yes do does did can could will would should may might must about into
over under also just very more most less some any all each per via have has had get got want wants wanted need needs needed like""".split())

_NUMBER_WORDS = {"one": "1", "two": "2", "three": "3", "four": "4", "five": "5", "six": "6", "seven": "7", "eight": "8", "nine": "9",
                 "ten": "10", "eleven": "11", "twelve": "12", "fifteen": "15", "twenty": "20", "thirty": "30", "forty": "40",
                 "fifty": "50", "hundred": "100"}


def _norm_tokens(text: str) -> set[str]:
    # Currency symbols are separated from amounts so "₹5 lakh" matches "five lakh" / "Rs 5 lakh".
    cleaned = text.lower().replace(",", "").replace("₹", " ").replace("rs.", " ")
    toks = re.findall(r"[a-z0-9]+", cleaned)
    out = set()
    for t in toks:
        out.add(_NUMBER_WORDS.get(t, t))
        if t.endswith("s") and len(t) > 4:
            out.add(t[:-1])
    return out


@dataclass
class GroundedFact:
    value: str
    segment_ids: list[int]
    start_sec: float | None
    end_sec: float | None
    confidence: float
    grounded: bool

    def as_dict(self, extraction_type: str) -> dict:
        return {"value": self.value, "segment_ids": self.segment_ids, "start_sec": self.start_sec, "end_sec": self.end_sec,
                "confidence": round(self.confidence, 3), "grounded": self.grounded, "extraction_type": extraction_type}


def ground(fact: FactOut | None, segments_by_id: dict[int, dict]) -> GroundedFact | None:
    """Returns None for facts that cite no existing segment (unsupported → dropped)."""
    if fact is None or not fact.value.strip():
        return None
    ids = sorted({i for i in fact.segment_ids if i in segments_by_id})
    if not ids:
        return None
    cited = " ".join(segments_by_id[i]["text"] for i in ids)
    cited_tokens = _norm_tokens(cited)
    value_tokens = _norm_tokens(fact.value)

    numbers = {t for t in value_tokens if any(c.isdigit() for c in t)}
    numbers_ok = all(n in cited_tokens for n in numbers)
    content = {t for t in value_tokens if t not in _STOP and len(t) >= 4 and not t.isdigit()}
    words_ok = not content or bool(content & cited_tokens)

    grounded = numbers_ok and words_ok
    conf = max(0.0, min(1.0, fact.confidence)) * (1.0 if grounded else 0.5)
    return GroundedFact(fact.value.strip(), ids, segments_by_id[ids[0]]["start"], segments_by_id[ids[-1]]["end"], conf, grounded)


def ground_all(facts: list[FactOut], segments_by_id: dict[int, dict]) -> list[GroundedFact]:
    out = []
    seen = set()
    for f in facts:
        g = ground(f, segments_by_id)
        if g and g.value.lower() not in seen:
            seen.add(g.value.lower())
            out.append(g)
    return out
