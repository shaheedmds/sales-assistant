import copy
import os
from datetime import UTC, datetime, timedelta

import pytest
from sqlalchemy import select

from app.core.database import session_factory, utcnow
from app.models import AIFeedback, Recording
from app.services.retention import apply_retention_all
from tests.conftest import DRAFTS, EXTRACTION, SUMMARY, pg_available, register, sample_transcript
from tests.test_recordings_pipeline import _setup_call, _upload

API = "/api/v1"


def _customer(client, h, name="Priya"):
    return client.post(f"{API}/customers", json={"name": name, "phone_number": "9000000001"}, headers=h).json()


def test_action_lifecycle_feedback_and_timeline(client, auth):
    c = _customer(client, auth)
    a = client.post(f"{API}/actions", json={"customer_id": c["id"], "title": "Call back about pricing", "action_type": "call", "status": "suggested",
                                            "source_type": "ai_suggestion"}, headers=auth).json()
    assert client.post(f"{API}/actions", json={"customer_id": c["id"], "title": "call back about the PRICING", "action_type": "call"}, headers=auth).status_code == 409
    assert client.post(f"{API}/actions/{a['id']}/accept", headers=auth).json()["status"] == "accepted"
    edited = client.put(f"{API}/actions/{a['id']}", json={"due_date": "2026-12-01", "due_time": "10:30"}, headers=auth).json()
    assert edited["due_time"] == "10:30"
    future = (utcnow() + timedelta(days=3)).strftime("%Y-%m-%dT%H:%M")
    rem = client.post(f"{API}/reminders", json={"action_id": a["id"], "local_date_time": future}, headers=auth)
    assert rem.status_code == 201
    assert client.post(f"{API}/reminders", json={"action_id": a["id"], "local_date_time": future}, headers=auth).json()["error"]["code"] == "duplicate_reminder"
    done = client.post(f"{API}/actions/{a['id']}/complete", headers=auth).json()
    assert done["status"] == "completed" and done["completed_at"]
    assert client.get(f"{API}/reminders", params={"status": "completed"}, headers=auth).json()[0]["id"] == rem.json()["id"]
    types = [i["interaction_type"] for i in client.get(f"{API}/customers/{c['id']}/timeline", headers=auth).json()]
    assert "task_completed" in types and "task_created" in types
    with session_factory()() as db:
        assert sorted(f.feedback_type.value for f in db.scalars(select(AIFeedback))) == ["accepted", "completed", "edited"]
    # After completion a similar action can be created again.
    assert client.post(f"{API}/actions", json={"customer_id": c["id"], "title": "Call back about pricing", "action_type": "call"}, headers=auth).status_code == 201


def test_reminder_time_rules(client, auth):
    c = _customer(client, auth)
    a = client.post(f"{API}/actions", json={"customer_id": c["id"], "title": "Demo", "action_type": "demo"}, headers=auth).json()
    assert client.post(f"{API}/reminders", json={"action_id": a["id"], "local_date_time": "2020-01-01T10:00"}, headers=auth).json()["error"]["code"] == "time_in_past"
    r = client.post(f"{API}/reminders", json={"action_id": a["id"], "local_date_time": "2030-03-10T15:00", "zone_id": "Asia/Kolkata"}, headers=auth).json()
    assert r["reminder_time"].startswith("2030-03-10T09:30:00")            # 15:00 IST == 09:30 UTC
    # DST: 2030-03-10 02:30 doesn't exist in New York; stored consistently, not rejected.
    a2 = client.post(f"{API}/actions", json={"customer_id": c["id"], "title": "Ping US client", "action_type": "message"}, headers=auth).json()
    r2 = client.post(f"{API}/reminders", json={"action_id": a2["id"], "local_date_time": "2030-03-10T02:30", "zone_id": "America/New_York"}, headers=auth)
    assert r2.status_code == 201


def test_dismiss_and_snooze(client, auth):
    c = _customer(client, auth)
    a = client.post(f"{API}/actions", json={"customer_id": c["id"], "title": "Send brochure", "action_type": "message", "status": "suggested", "source_type": "ai_suggestion"}, headers=auth).json()
    assert client.post(f"{API}/actions/{a['id']}/snooze", json={"until": "2020-01-01T00:00:00Z"}, headers=auth).status_code == 422
    until = (datetime.now(UTC) + timedelta(hours=2)).isoformat()
    assert client.post(f"{API}/actions/{a['id']}/snooze", json={"until": until}, headers=auth).json()["status"] == "snoozed"
    d = client.post(f"{API}/actions/{a['id']}/dismiss", json={"feedback_type": "rejected", "user_comment": "Already sent"}, headers=auth).json()
    assert d["status"] == "dismissed"


def _run_call(client, h, providers, cust_id, extraction, start="2026-11-25T05:30:00Z", audio_freq=440.0):
    llm, stt = providers
    call = client.post(f"{API}/calls", json={"customer_id": cust_id, "call_type": "outgoing", "start_time": start, "duration_sec": 60}, headers=h).json()
    from tests.conftest import wav_bytes
    rec = _upload(client, h, call["id"], wav_bytes(3.0, freq=audio_freq)).json()
    stt.results.append(sample_transcript())
    llm.queue("SummaryOutput", SUMMARY); llm.queue("ExtractionOutput", extraction); llm.queue("NBAOutput", {"actions": []}); llm.queue("DraftsOutput", DRAFTS)
    client.post(f"{API}/recordings/{rec['id']}/process", headers=h)
    assert client.get(f"{API}/calls/{call['id']}", headers=h).json()["processing_status"] == "completed"
    return call


def test_conflicting_budget_across_calls_is_surfaced_and_resolvable(client, auth, providers):
    c = _customer(client, auth)
    _run_call(client, auth, providers, c["id"], EXTRACTION)
    second = copy.deepcopy(EXTRACTION)
    second["budget"] = {"value": "₹8 lakh", "segment_ids": [2], "confidence": 0.9}
    # Make the transcript support "8 lakh" for this call so the fact is grounded.
    import tests.conftest as cf
    seg = cf.SAMPLE_SEGMENTS[2]
    cf.SAMPLE_SEGMENTS[2] = seg.model_copy(update={"text": "Our budget is now eight lakh, and we want to finalise within two weeks."})
    try:
        _run_call(client, auth, providers, c["id"], second, start="2026-11-28T05:30:00Z", audio_freq=520.0)
    finally:
        cf.SAMPLE_SEGMENTS[2] = seg
    mem = client.get(f"{API}/customers/{c['id']}/memory", headers=auth).json()
    budgets = [m for m in mem if m["category"] == "budget"]
    assert len(budgets) == 2 and all(m["validity_status"] == "conflicting" for m in budgets)
    newer = next(m for m in budgets if "8" in m["fact"])
    assert newer["conflicts_with_id"] == next(m for m in budgets if "5" in m["fact"])["id"]
    # Profile field was set from the first call and is NOT silently overwritten.
    assert client.get(f"{API}/customers/{c['id']}", headers=auth).json()["budget"] == "₹5 lakh"
    resolved = client.post(f"{API}/customers/{c['id']}/memory/{newer['id']}/resolve", json={"keep": "this"}, headers=auth).json()
    assert {m["fact"]: m["validity_status"] for m in resolved} == {"Budget: ₹8 lakh": "active", "Budget: ₹5 lakh": "superseded"}


def test_deleting_customer_removes_audio_and_derived_data(client, auth, providers, storage):
    llm, stt = providers
    cust, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"]).json()
    from tests.conftest import script_full_run
    script_full_run(llm, stt)
    client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    assert storage.exists(rec["cloud_storage_key"])
    assert client.delete(f"{API}/customers/{cust['id']}", headers=auth).status_code == 204
    assert not storage.exists(rec["cloud_storage_key"])
    for path in (f"/calls/{call['id']}", f"/recordings/{rec['id']}", f"/calls/{call['id']}/transcript"):
        assert client.get(API + path, headers=auth).status_code == 404
    assert client.get(f"{API}/actions", headers=auth).json() == []


def test_account_deletion_and_export(client, providers, storage):
    h = register(client, "del@example.com")
    cust, call = _setup_call(client, h)
    rec = _upload(client, h, call["id"]).json()
    export = client.get(f"{API}/me/export", headers=h).json()
    assert export["customers"][0]["name"] == "Priya Raman" and "password_hash" not in str(export)
    assert client.delete(f"{API}/me", headers=h).status_code == 204
    assert not storage.exists(rec["cloud_storage_key"])
    assert client.get(f"{API}/me", headers=h).status_code == 401
    assert client.post(f"{API}/auth/login", json={"email": "del@example.com", "password": "correct-horse-battery"}).status_code == 401


def test_retention_deletes_old_audio_only(client, auth, storage):
    _, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"]).json()
    client.put(f"{API}/me", json={"recording_retention_days": 30}, headers=auth)
    with session_factory()() as db:
        assert apply_retention_all(db) == 0
        r = db.get(Recording, rec["id"])
        r.created_at = utcnow() - timedelta(days=31)
        db.commit()
        assert apply_retention_all(db) == 1
        assert db.get(Recording, rec["id"]).processing_status.value == "expired"
    assert not storage.exists(rec["cloud_storage_key"])
    assert client.post(f"{API}/recordings/{rec['id']}/process", headers=auth).status_code == 410


def test_insights_from_stored_data(client, auth):
    c = _customer(client, auth)
    now = datetime.now(UTC)
    for i, (t, d) in enumerate([("incoming", 120), ("outgoing", 60), ("missed", 0)]):
        client.post(f"{API}/calls", json={"customer_id": c["id"], "call_type": t, "start_time": (now - timedelta(hours=i)).isoformat(), "duration_sec": d}, headers=auth)
    s = client.get(f"{API}/insights/overview", params={"days": 7}, headers=auth).json()
    assert (s["calls"], s["connected_calls"], s["missed_calls"], s["total_talk_sec"], s["avg_call_sec"], s["customers_contacted"]) == (3, 2, 1, 180, 90, 1)


@pytest.mark.skipif(not pg_available(), reason="set TEST_PG_URL to a PostgreSQL database to run migration tests")
def test_alembic_migrations_on_postgres():
    from alembic import command
    from alembic.config import Config
    os.environ["DATABASE_URL"] = os.environ["TEST_PG_URL"]
    from app.core import config as cfg
    cfg.get_settings.cache_clear()
    try:
        alembic_cfg = Config(os.path.join(os.path.dirname(__file__), "..", "alembic.ini"))
        alembic_cfg.set_main_option("script_location", os.path.join(os.path.dirname(__file__), "..", "migrations"))
        command.downgrade(alembic_cfg, "base")
        command.upgrade(alembic_cfg, "head")
        command.downgrade(alembic_cfg, "base")
        command.upgrade(alembic_cfg, "head")
    finally:
        cfg.get_settings.cache_clear()
