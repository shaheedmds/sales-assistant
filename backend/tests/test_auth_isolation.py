from tests.conftest import register


def test_register_login_refresh_rotation_and_reuse_detection(client):
    r = client.post("/api/v1/auth/register", json={"email": "A@Example.com", "password": "long-enough-pw", "name": "A"})
    assert r.status_code == 201
    assert client.post("/api/v1/auth/register", json={"email": "a@example.com", "password": "long-enough-pw"}).status_code == 409
    assert client.post("/api/v1/auth/login", json={"email": "a@example.com", "password": "wrong-password"}).json()["error"]["code"] == "invalid_credentials"
    tok = client.post("/api/v1/auth/login", json={"email": "a@example.com", "password": "long-enough-pw"}).json()
    new = client.post("/api/v1/auth/refresh", json={"refresh_token": tok["refresh_token"]})
    assert new.status_code == 200 and new.json()["refresh_token"] != tok["refresh_token"]
    # Re-using the rotated token → all sessions revoked.
    reuse = client.post("/api/v1/auth/refresh", json={"refresh_token": tok["refresh_token"]})
    assert reuse.status_code == 401 and reuse.json()["error"]["code"] == "token_reuse"
    assert client.post("/api/v1/auth/refresh", json={"refresh_token": new.json()["refresh_token"]}).status_code == 401


def test_password_policy_and_protected_routes(client):
    assert client.post("/api/v1/auth/register", json={"email": "b@example.com", "password": "short"}).status_code == 422
    assert client.get("/api/v1/customers").status_code == 401
    assert client.get("/api/v1/customers", headers={"Authorization": "Bearer garbage"}).status_code == 401


def test_logout_revokes_refresh(client):
    tok = client.post("/api/v1/auth/register", json={"email": "c@example.com", "password": "long-enough-pw"}).json()
    assert client.post("/api/v1/auth/logout", json={"refresh_token": tok["refresh_token"]}).status_code == 204
    assert client.post("/api/v1/auth/refresh", json={"refresh_token": tok["refresh_token"]}).status_code == 401


def test_auth_rate_limit(client):
    codes = [client.post("/api/v1/auth/login", json={"email": "x@example.com", "password": "nope-nope-nope"}).status_code for _ in range(12)]
    assert codes[-1] == 429


def test_users_cannot_see_each_others_data(client):
    a = register(client, "alice@example.com")
    b = register(client, "bob@example.com")
    cust = client.post("/api/v1/customers", json={"name": "Alice's lead", "phone_number": "9845012345"}, headers=a).json()
    call = client.post("/api/v1/calls", json={"customer_id": cust["id"], "start_time": "2026-11-25T05:30:00Z", "call_type": "incoming"}, headers=a).json()
    for path in (f"/api/v1/customers/{cust['id']}", f"/api/v1/calls/{call['id']}", f"/api/v1/customers/{cust['id']}/memory"):
        assert client.get(path, headers=b).status_code == 404
    assert client.get("/api/v1/customers", headers=b).json() == []
    assert client.delete(f"/api/v1/customers/{cust['id']}", headers=b).status_code == 404
    # Bob can't attach Alice's customer to his own call, nor hijack her ids.
    assert client.post("/api/v1/calls", json={"customer_id": cust["id"], "start_time": "2026-11-25T05:30:00Z"}, headers=b).status_code == 404
    assert client.post("/api/v1/customers", json={"id": cust["id"], "name": "hijack"}, headers=b).status_code == 409
    assert client.get(f"/api/v1/customers/{cust['id']}", headers=a).json()["name"] == "Alice's lead"


def test_naive_timestamps_are_rejected(client, auth):
    r = client.post("/api/v1/calls", json={"start_time": "2026-11-25T05:30:00"}, headers=auth)
    assert r.status_code == 422 and r.json()["error"]["code"] == "validation_error"
