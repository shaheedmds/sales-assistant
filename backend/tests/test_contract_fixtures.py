"""Runs the real pipeline and writes the actual API responses to the Android test resources.
The Android unit test `ApiContractTest` decodes these with the app's DTOs, so a breaking API change
fails the Android build. Re-run: pytest tests/test_contract_fixtures.py"""
import json
from pathlib import Path

from tests.conftest import script_full_run
from tests.test_recordings_pipeline import _setup_call, _upload

OUT = Path(__file__).resolve().parents[2] / "android/app/src/test/resources/contract"
API = "/api/v1"


def test_write_contract_fixtures(client, auth, providers):
    llm, stt = providers
    cust, call = _setup_call(client, auth)
    rec = _upload(client, auth, call["id"])
    script_full_run(llm, stt)
    client.post(f"{API}/recordings/{rec.json()['id']}/process", headers=auth)
    dup = _upload(client, auth, call["id"])
    responses = {
        "token_pair": client.post(f"{API}/auth/login", json={"email": "priya.seller@example.com", "password": "correct-horse-battery"}).json(),
        "customer": client.get(f"{API}/customers/{cust['id']}", headers=auth).json(),
        "call": client.get(f"{API}/calls/{call['id']}", headers=auth).json(),
        "recording": rec.json(),
        "duplicate_error": dup.json(),
        "pipeline": client.get(f"{API}/calls/{call['id']}/pipeline", headers=auth).json(),
        "transcript": client.get(f"{API}/calls/{call['id']}/transcript", headers=auth).json(),
        "analysis": client.get(f"{API}/calls/{call['id']}/analysis", headers=auth).json(),
        "actions": client.get(f"{API}/actions", params={"call_id": call["id"]}, headers=auth).json(),
        "memory": client.get(f"{API}/customers/{cust['id']}/memory", headers=auth).json(),
        "drafts": client.get(f"{API}/calls/{call['id']}/drafts", headers=auth).json(),
        "process": {"call_id": call["id"], "status": "queued"},
        "user": client.get(f"{API}/me", headers=auth).json(),
    }
    assert dup.status_code == 409
    OUT.mkdir(parents=True, exist_ok=True)
    for name, body in responses.items():
        (OUT / f"{name}.json").write_text(json.dumps(body, indent=2, ensure_ascii=False))
