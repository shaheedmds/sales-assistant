import hashlib

from sqlalchemy import func, select

from app.ai.llm.base import LLMRefusal, LLMTransientError
from app.ai.stt.base import STTTransientError
from app.core.database import session_factory
from app.models import Action, CustomerMemory, Draft, Interaction, PipelineStageRun
from tests.conftest import DRAFTS, EXTRACTION, NBA, SUMMARY, register, sample_transcript, script_full_run, wav_bytes

API = "/api/v1"


def _setup_call(client, h, with_customer=True):
    cust = client.post(f"{API}/customers", json={"name": "Priya Raman", "phone_number": "+91 90000 00001", "company": "Northwind"}, headers=h).json() if with_customer else None
    call = client.post(f"{API}/calls", json={"customer_id": cust["id"] if cust else None, "phone_number": "+91 90000 00001",
                                             "call_type": "incoming", "call_status": "answered", "start_time": "2026-11-25T05:30:00Z", "duration_sec": 51,
                                             "source": "recording"}, headers=h).json()
    return cust, call


def _upload(client, h, call_id, data=None, **extra):
    data = data or wav_bytes(3.0)
    form = {"call_id": call_id, "checksum_sha256": hashlib.sha256(data).hexdigest(), **extra}
    return client.post(f"{API}/recordings/upload", files={"file": ("Call recording Priya_261125_110000.wav", data, "audio/wav")}, data=form, headers=h)


def test_upload_requires_cloud_consent(client):
    h = register(client, cloud=False)
    _, call = _setup_call(client, h)
    r = _upload(client, h, call["id"])
    assert r.status_code == 403 and r.json()["error"]["code"] == "cloud_disabled"


def test_upload_validation(client, auth, storage, monkeypatch):
    _, call = _setup_call(client, auth)
    data = wav_bytes(3.0)
    bad = client.post(f"{API}/recordings/upload", files={"file": ("x.wav", data, "audio/wav")}, data={"call_id": call["id"], "checksum_sha256": "0" * 64}, headers=auth)
    assert bad.json()["error"]["code"] == "checksum_mismatch"
    pdf = client.post(f"{API}/recordings/upload", files={"file": ("x.m4a", b"%PDF-1.7 definitely not audio", "audio/mp4")}, data={"call_id": call["id"]}, headers=auth)
    assert pdf.status_code == 415
    ok = _upload(client, auth, call["id"], data)
    assert ok.status_code == 201 and ok.json()["format"] == "wav" and ok.json()["duration_ms"] > 2000
    key = ok.json()["cloud_storage_key"]
    assert storage.exists(key) and data not in open(storage._path(key), "rb").read()  # encrypted at rest
    dup = _upload(client, auth, call["id"], data)
    assert dup.status_code == 201 and dup.json()["id"] == ok.json()["id"]          # same file → same recording, no copy
    from app.core import config
    monkeypatch.setattr(config.get_settings(), "max_upload_mb", 0)
    assert _upload(client, auth, call["id"], wav_bytes(1.0, freq=300)).status_code == 413


def test_end_to_end_pipeline(client, auth, providers):
    llm, stt = providers
    cust, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"]).json()
    script_full_run(llm, stt)
    r = client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    assert r.status_code == 202

    pipe = client.get(f"{API}/calls/{call['id']}/pipeline", headers=auth).json()
    assert pipe["processing_status"] == "completed", pipe
    assert [s["stage"] for s in pipe["stages"]] == ["validate_audio", "transcribe", "summarize", "extract", "identify_customer", "memory_update", "recommend", "drafts", "timeline"]
    assert all(s["status"] == "succeeded" and s["finished_at"] for s in pipe["stages"])

    t = client.get(f"{API}/calls/{call['id']}/transcript", headers=auth).json()
    assert t["diarized"] and t["segments"][3]["speaker"] == "speaker_1"

    a = client.get(f"{API}/calls/{call['id']}/analysis", headers=auth).json()
    assert a["buying_intent"] == "high" and a["sentiment"] == "positive"
    assert a["budget"]["value"] == "₹5 lakh" and a["budget"]["start_sec"] == 16.0 and a["budget"]["grounded"]
    comps = {c["value"]: c["grounded"] for c in a["competitors"]}
    assert comps == {"Contoso Office": True, "Fabrikam Furniture": False}       # unsupported fact flagged
    assert a["risks"] == []                                                      # fact citing missing segment dropped
    assert {c["owner"] for c in a["commitments"]} == {"salesperson", "customer"}

    acts = client.get(f"{API}/actions", params={"call_id": call["id"]}, headers=auth).json()
    by = {x["title"]: x for x in acts}
    assert set(by) == {"Send quotation for 40 workstations", "Product demo at Northwind", "Check purchase decision"}  # duplicate dropped
    assert by["Send quotation for 40 workstations"]["priority"] == "critical" and by["Send quotation for 40 workstations"]["due_date"] == "2026-11-25"
    assert by["Send quotation for 40 workstations"]["due_time"] is None                           # "this evening" → no invented time
    assert by["Product demo at Northwind"]["due_date"] == "2026-11-27" and by["Product demo at Northwind"]["due_time"] == "15:00"
    assert by["Check purchase decision"]["due_date"] == "2026-12-09"
    assert all(x["status"] == "suggested" and x["requires_approval"] for x in acts)

    mem = client.get(f"{API}/customers/{cust['id']}/memory", headers=auth).json()
    facts = {m["fact"] for m in mem}
    assert "Budget: ₹5 lakh" in facts and "Comparing with Contoso Office" in facts
    assert not any("Fabrikam" in f for f in facts)                              # unverified facts stay out of memory
    profile = client.get(f"{API}/customers/{cust['id']}", headers=auth).json()
    assert profile["budget"] == "₹5 lakh" and "Modular workstations" in profile["products_of_interest"]

    assert len(client.get(f"{API}/calls/{call['id']}/drafts", headers=auth).json()) == 2
    tl = client.get(f"{API}/customers/{cust['id']}/timeline", headers=auth).json()
    assert {"incoming_call", "recording_imported", "ai_summary"} <= {i["interaction_type"] for i in tl}

    # The NBA prompt saw the customer's history and the open actions list.
    nba_prompt = next(p for name, p in llm.calls if name == "NBAOutput")
    assert "Known facts" in nba_prompt


def test_rerun_is_idempotent_and_reuses_transcript(client, auth, providers):
    llm, stt = providers
    cust, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"]).json()
    script_full_run(llm, stt)
    client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    for name, payload in (("SummaryOutput", SUMMARY), ("ExtractionOutput", EXTRACTION), ("NBAOutput", NBA), ("DraftsOutput", DRAFTS)):
        llm.queue(name, payload)
    client.post(f"{API}/calls/{call['id']}/analyze", json={"from_stage": "summarize"}, headers=auth)
    assert stt.calls == 1                                                          # not transcribed again
    with session_factory()() as db:
        assert db.scalar(select(func.count()).select_from(Action).where(Action.call_id == call["id"])) == 3
        assert db.scalar(select(func.count()).select_from(Draft).where(Draft.call_id == call["id"])) == 2
        n_mem = db.scalar(select(func.count()).select_from(CustomerMemory).where(CustomerMemory.customer_id == cust["id"]))
        assert n_mem == 6
        assert db.scalar(select(func.count()).select_from(Interaction).where(Interaction.call_id == call["id"], Interaction.interaction_type == "ai_summary")) == 1


def test_missing_customer_pauses_then_resumes(client, auth, providers):
    llm, stt = providers
    _, call = _setup_call(client, auth, with_customer=False)
    rec = _upload(client, auth, call["id"]).json()
    stt.results.append(sample_transcript()); llm.queue("SummaryOutput", SUMMARY); llm.queue("ExtractionOutput", EXTRACTION)
    client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    pipe = client.get(f"{API}/calls/{call['id']}/pipeline", headers=auth).json()
    assert pipe["processing_status"] == "needs_input"
    assert next(s for s in pipe["stages"] if s["stage"] == "identify_customer")["status"] == "needs_input"
    cust = client.post(f"{API}/customers", json={"name": "Priya"}, headers=auth).json()
    client.post(f"{API}/calls/{call['id']}/associate-customer", json={"customer_id": cust["id"]}, headers=auth)
    llm.queue("NBAOutput", NBA); llm.queue("DraftsOutput", DRAFTS)
    client.post(f"{API}/calls/{call['id']}/analyze", json={"from_stage": "identify_customer"}, headers=auth)
    assert client.get(f"{API}/calls/{call['id']}/pipeline", headers=auth).json()["processing_status"] == "completed"
    assert [n for n, _ in llm.calls].count("SummaryOutput") == 1                  # summary not regenerated


def test_transient_failures_are_retried_and_permanent_ones_fail(client, auth, providers):
    llm, stt = providers
    _, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"]).json()
    stt.results += [STTTransientError("timeout", "network"), sample_transcript()]
    llm.queue("SummaryOutput", LLMTransientError("overloaded", "provider_5xx")); llm.queue("SummaryOutput", SUMMARY)
    llm.queue("ExtractionOutput", LLMRefusal("declined", "refusal"))
    client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    pipe = {s["stage"]: s for s in client.get(f"{API}/calls/{call['id']}/pipeline", headers=auth).json()["stages"]}
    assert pipe["transcribe"]["status"] == "succeeded" and pipe["transcribe"]["attempts"] == 2
    assert pipe["summarize"]["status"] == "succeeded" and pipe["summarize"]["attempts"] == 2
    assert pipe["extract"]["status"] == "failed" and pipe["extract"]["error_code"] == "refusal"
    assert client.get(f"{API}/calls/{call['id']}", headers=auth).json()["processing_status"] == "failed"
    assert "recommend" not in pipe                                                  # nothing after a failure ran


def test_invalid_output_exhausts_retries(client, auth, providers):
    llm, stt = providers
    _, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"]).json()
    stt.results.append(sample_transcript())
    for _ in range(4):
        llm.queue("SummaryOutput", {"summary": "x"})  # missing fields every time
    client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    with session_factory()() as db:
        run = db.scalar(select(PipelineStageRun).where(PipelineStageRun.call_id == call["id"], PipelineStageRun.stage == "summarize"))
        assert run.status == "failed" and run.attempts == 4 and run.error_code == "invalid_output"


def test_analyze_without_recording_or_consent(client, auth):
    _, call = _setup_call(client, auth)
    assert client.post(f"{API}/calls/{call['id']}/analyze", json={}, headers=auth).json()["error"]["code"] == "no_recording"
    client.put(f"{API}/me", json={"cloud_processing_enabled": False}, headers=auth)
    assert client.post(f"{API}/calls/{call['id']}/analyze", json={}, headers=auth).status_code == 403


def test_transcript_correction_keeps_ids(client, auth, providers):
    llm, stt = providers
    _, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"]).json()
    script_full_run(llm, stt)
    client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    t = client.get(f"{API}/calls/{call['id']}/transcript", headers=auth).json()
    t["segments"][2]["text"] = "Our budget is around six lakh."
    r = client.put(f"{API}/calls/{call['id']}/transcript", json={"segments": t["segments"], "speaker_labels": {"speaker_1": "salesperson"}}, headers=auth)
    assert r.status_code == 200 and r.json()["edited_by_user"] and "six lakh" in r.json()["full_text"]
    t["segments"][0]["id"] = 999
    assert client.put(f"{API}/calls/{call['id']}/transcript", json={"segments": t["segments"]}, headers=auth).status_code == 422
    assert client.put(f"{API}/calls/{call['id']}/transcript", json={"segments": [], "speaker_labels": {"speaker_1": "boss"}}, headers=auth).status_code == 422


def test_lost_audio_is_reported_and_reupload_restores_it(client, auth, providers, storage):
    """Free hosting wipes the disk on redeploy: the pipeline must say so, and re-uploading the same file must work."""
    llm, stt = providers
    _, call = _setup_call(client, auth)
    data = wav_bytes(3.0, freq=610)
    rec = _upload(client, auth, call["id"], data).json()
    storage.delete(rec["cloud_storage_key"])                       # simulate the wipe
    assert client.post(f"{API}/recordings/{rec['id']}/process", headers=auth).json()["error"]["code"] == "audio_expired"
    again = _upload(client, auth, call["id"], data)                  # same checksum → restored, not 409
    assert again.status_code == 201 and again.json()["id"] == rec["id"] and storage.exists(again.json()["cloud_storage_key"])
    script_full_run(llm, stt)
    client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    assert client.get(f"{API}/calls/{call['id']}", headers=auth).json()["processing_status"] == "completed"


def test_audio_lost_mid_pipeline_fails_with_clear_message(client, auth, providers, storage):
    llm, stt = providers
    _, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"], wav_bytes(3.0, freq=640)).json()
    stt.results.append(sample_transcript())
    real_get = storage.get
    calls = {"n": 0}
    def flaky_get(key):                                             # present for validation, gone for transcription
        calls["n"] += 1
        if calls["n"] > 1:
            from app.integrations.storage import StorageError
            raise StorageError("object not found")
        return real_get(key)
    storage.get = flaky_get
    client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    st = {s["stage"]: s for s in client.get(f"{API}/calls/{call['id']}/pipeline", headers=auth).json()["stages"]}
    assert st["transcribe"]["error_code"] == "audio_missing" and "upload it again" in st["transcribe"]["error_message"]
    assert client.get(f"{API}/recordings/{rec['id']}", headers=auth).json()["cloud_storage_key"] is None


def test_job_killed_by_restart_does_not_block_retries(client, auth, providers):
    """A redeploy kills an in-process analysis and leaves status=processing; retries must restart it."""
    from datetime import timedelta

    from app.core.database import utcnow
    from app.models import Call
    llm, stt = providers
    _, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"], wav_bytes(3.0, freq=700)).json()
    with session_factory()() as db:
        c = db.get(Call, call["id"]); c.processing_status = "processing"
        db.add(PipelineStageRun(call_id=call["id"], stage="validate_audio", status="running", attempts=1, started_at=utcnow() - timedelta(minutes=30)))
        db.commit()
    script_full_run(llm, stt)
    r = client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    assert r.json()["status"] == "queued"
    assert client.get(f"{API}/calls/{call['id']}", headers=auth).json()["processing_status"] == "completed"


def test_recent_activity_is_not_restarted(client, auth):
    from app.core.database import utcnow
    from app.models import Call
    _, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"], wav_bytes(3.0, freq=720)).json()
    with session_factory()() as db:
        c = db.get(Call, call["id"]); c.processing_status = "processing"
        db.add(PipelineStageRun(call_id=call["id"], stage="transcribe", status="running", attempts=1, started_at=utcnow()))
        db.commit()
    assert client.post(f"{API}/recordings/{rec['id']}/process", headers=auth).json()["status"] == "processing"


def test_same_file_for_a_new_call_moves_the_recording_to_that_call(client, auth, providers):
    """Regression: reinstall/re-created call → the 409 pointed at the OLD call and the new one was never analysed."""
    llm, stt = providers
    cust, old = _setup_call(client, auth)
    data = wav_bytes(3.0, freq=760)
    rec = _upload(client, auth, old["id"], data).json()
    new = client.post(f"{API}/calls", json={"customer_id": cust["id"], "start_time": "2026-11-25T05:30:00Z"}, headers=auth).json()
    again = _upload(client, auth, new["id"], data)
    assert again.status_code == 201 and again.json()["id"] == rec["id"] and again.json()["call_id"] == new["id"]
    assert client.get(f"{API}/calls/{old['id']}", headers=auth).json()["recording_id"] is None
    script_full_run(llm, stt)
    client.post(f"{API}/recordings/{rec['id']}/process", headers=auth)
    assert client.get(f"{API}/calls/{new['id']}", headers=auth).json()["processing_status"] == "completed"
