import io
import math
import os
import struct
import tempfile
import wave

# Configure BEFORE the app is imported.
os.environ.setdefault("ENVIRONMENT", "test")
os.environ["TASK_MODE"] = "inline"
os.environ["INLINE_RETRY_BACKOFF_S"] = "0"
os.environ["LLM_PROVIDER"] = "scripted"
os.environ["STT_PROVIDER"] = "scripted"
os.environ["RATE_LIMIT_ENABLED"] = "true"
_tmp = tempfile.mkdtemp(prefix="sa-test-")
os.environ["DATABASE_URL"] = os.environ.get("TEST_DATABASE_URL", f"sqlite:///{_tmp}/test.db")

import pytest  # noqa: E402
from cryptography.fernet import Fernet  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402
from sqlalchemy import text  # noqa: E402

from app.ai.factory import set_providers  # noqa: E402
from app.ai.llm.scripted import ScriptedLLM  # noqa: E402
from app.ai.stt.base import Segment, TranscriptResult  # noqa: E402
from app.ai.stt.scripted import ScriptedSTT  # noqa: E402
from app.core.database import Base, make_engine, set_engine  # noqa: E402
from app.core.ratelimit import limiter  # noqa: E402
from app.integrations.storage import LocalEncryptedStorage, set_storage  # noqa: E402
from app.main import app  # noqa: E402

engine = make_engine(os.environ["DATABASE_URL"])
set_engine(engine)


@pytest.fixture(autouse=True)
def _fresh_db():
    Base.metadata.drop_all(engine)
    Base.metadata.create_all(engine)
    limiter.reset()
    yield


@pytest.fixture
def storage(tmp_path):
    s = LocalEncryptedStorage(str(tmp_path / "objects"), Fernet.generate_key())
    set_storage(s)
    yield s
    set_storage(None)


@pytest.fixture
def llm():
    return ScriptedLLM()


@pytest.fixture
def stt():
    return ScriptedSTT()


@pytest.fixture
def providers(llm, stt):
    set_providers(llm, stt)
    yield llm, stt
    set_providers(None, None)


@pytest.fixture
def client(storage, providers):
    with TestClient(app) as c:
        yield c


def register(client, email="priya.seller@example.com", password="correct-horse-battery", cloud=True, tz="Asia/Kolkata") -> dict:
    r = client.post("/api/v1/auth/register", json={"email": email, "password": password, "name": "Test Seller", "timezone": tz})
    assert r.status_code == 201, r.text
    h = {"Authorization": f"Bearer {r.json()['access_token']}"}
    if cloud:
        assert client.put("/api/v1/me", json={"cloud_processing_enabled": True}, headers=h).status_code == 200
    return h


@pytest.fixture
def auth(client):
    return register(client)


def wav_bytes(seconds: float = 3.0, freq: float = 440.0, rate: int = 8000) -> bytes:
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(rate)
        w.writeframes(b"".join(struct.pack("<h", int(8000 * math.sin(2 * math.pi * freq * i / rate))) for i in range(int(seconds * rate))))
    return buf.getvalue()


SAMPLE_SEGMENTS = [
    Segment(id=0, speaker="speaker_1", start=0.0, end=6.2, text="Hi Priya, thanks for calling back. Did you get a chance to look at the catalogue?"),
    Segment(id=1, speaker="speaker_2", start=6.4, end=15.8, text="Yes, we liked the modular workstations. We need about forty seats for the new floor."),
    Segment(id=2, speaker="speaker_2", start=16.0, end=24.5, text="Our budget is around five lakh, and we want to finalise within two weeks."),
    Segment(id=3, speaker="speaker_1", start=24.7, end=31.0, text="Understood. I'll send you the quotation by this evening."),
    Segment(id=4, speaker="speaker_2", start=31.2, end=40.9, text="Great. We're also looking at Contoso Office, so the pricing needs to be competitive."),
    Segment(id=5, speaker="speaker_2", start=41.0, end=47.5, text="Can you come for a demo on Friday at 3 PM?"),
    Segment(id=6, speaker="speaker_1", start=47.6, end=51.0, text="Friday at 3 works. See you then."),
]


def sample_transcript() -> TranscriptResult:
    return TranscriptResult(segments=SAMPLE_SEGMENTS, language="en-IN", provider="scripted", diarized=True)


SUMMARY = {"summary": "Priya needs ~40 modular workstations, budget about ₹5 lakh, deciding within two weeks; comparing with Contoso Office. Quotation promised this evening; demo Friday 3 PM.",
           "discussion_points": ["Workstations for new floor", "Budget and timeline", "Competition", "Demo"], "call_outcome": "Quotation and demo agreed",
           "sentiment": "positive", "buying_intent": "high", "intent_rationale": "Budget, timeline and demo request stated"}

EXTRACTION = {
    "requirements": [{"value": "About 40 modular workstations for a new floor", "segment_ids": [1], "confidence": 0.9}],
    "products": [{"value": "Modular workstations", "segment_ids": [1], "confidence": 0.9}],
    "budget": {"value": "₹5 lakh", "segment_ids": [2], "confidence": 0.85},
    "purchase_timeline": {"value": "Within two weeks", "segment_ids": [2], "confidence": 0.85},
    "decision_maker": None,
    "objections": [{"value": "Pricing needs to be competitive", "segment_ids": [4], "confidence": 0.8}],
    "competitors": [{"value": "Contoso Office", "segment_ids": [4], "confidence": 0.9},
                    {"value": "Fabrikam Furniture", "segment_ids": [4], "confidence": 0.7}],  # not in transcript → ungrounded
    "questions": [], "buying_signals": [{"value": "Asked for a demo", "segment_ids": [5], "confidence": 0.85}],
    "risks": [{"value": "Invented risk", "segment_ids": [99], "confidence": 0.9}],  # cites a non-existent segment → dropped
    "commitments": [
        {"owner": "salesperson", "description": "Send the quotation", "date_phrase": "by this evening", "date_phrase_english": "this evening", "segment_ids": [3], "confidence": 0.95},
        {"owner": "customer", "description": "Attend a product demo", "date_phrase": "Friday at 3 PM", "date_phrase_english": "Friday at 3 PM", "segment_ids": [5, 6], "confidence": 0.9},
    ],
}

NBA = {"actions": [
    {"title": "Send quotation for 40 workstations", "description": None, "reason": "Promised on the call", "action_type": "send_quote",
     "source_type": "salesperson_commitment", "date_phrase_english": "this evening", "expected_outcome": "Quote received", "confidence": 0.95, "evidence_segment_ids": [3]},
    {"title": "Product demo at Northwind", "description": None, "reason": "Customer asked for a demo", "action_type": "demo",
     "source_type": "customer_commitment", "date_phrase_english": "Friday at 3 PM", "expected_outcome": "Demo done", "confidence": 0.9, "evidence_segment_ids": [5, 6]},
    {"title": "Check purchase decision", "description": None, "reason": "They decide within two weeks", "action_type": "call",
     "source_type": "ai_suggestion", "date_phrase_english": "after two weeks", "expected_outcome": "Decision", "confidence": 0.7, "evidence_segment_ids": [2]},
    {"title": "Send the quotation", "description": None, "reason": "dup", "action_type": "send_quote",
     "source_type": "ai_suggestion", "date_phrase_english": None, "expected_outcome": None, "confidence": 0.5, "evidence_segment_ids": []},
]}

DRAFTS = {"drafts": [
    {"kind": "whatsapp_followup", "subject": None, "body": "Hi Priya, thanks for your time today. I'll send the quotation this evening. See you Friday at 3 PM for the demo."},
    {"kind": "email_followup", "subject": "Quotation and demo", "body": "Hi Priya, ..."},
]}


def script_full_run(llm: ScriptedLLM, stt: ScriptedSTT) -> None:
    stt.results.append(sample_transcript())
    llm.queue("SummaryOutput", SUMMARY)
    llm.queue("ExtractionOutput", EXTRACTION)
    llm.queue("NBAOutput", NBA)
    llm.queue("DraftsOutput", DRAFTS)


def pg_available() -> bool:
    url = os.environ.get("TEST_PG_URL")
    if not url:
        return False
    try:
        with make_engine(url).connect() as c:
            c.execute(text("select 1"))
        return True
    except Exception:
        return False
