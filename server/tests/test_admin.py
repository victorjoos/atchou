import json

from fastapi.testclient import TestClient

from atchou_server.app import create_app
from atchou_server.config import Config

CFG = dict(google_client_id="cid", allowed_emails=("kid@example.com",), admin_emails=("boss@example.com",))


def client(tmp_path, **over):
    claims = {"alice": {"email": "boss@example.com", "email_verified": True, "name": "Boss B"},
              "kid": {"email": "kid@example.com", "email_verified": True, "name": "Kid K"}}
    c = TestClient(create_app(tmp_path, config=Config(**{**CFG, **over}), google_verifier=lambda t, cid: claims[t]))
    return c


def login(c, who):
    return {"Authorization": "Bearer " + c.post("/auth/google", json={"id_token": who}).json()["token"]}


def test_only_admins_reach_admin(tmp_path):
    c = client(tmp_path)
    boss, kid = login(c, "alice"), login(c, "kid")
    assert c.get("/admin/me", headers=boss).json() == {"admin": True}
    assert c.get("/admin/me", headers=kid).json() == {"admin": False}
    assert c.get("/admin/overview", headers=kid).status_code == 403
    assert c.get("/admin/overview").status_code == 401
    assert c.get("/admin/overview", headers=boss).json()["settings"]["allowed_emails"] == ["kid@example.com"]


def test_device_lifecycle(tmp_path):
    c = client(tmp_path)
    h = login(c, "alice")
    made = c.post("/admin/devices", json={"name": "salon"}, headers=h).json()
    assert c.get("/frame/image", headers={"Authorization": f"Bearer {made['token']}"}).status_code in (200, 204, 404)
    assert [d["name"] for d in c.get("/admin/overview", headers=h).json()["devices"]] == ["salon"]
    assert c.delete(f"/admin/devices/{made['id']}", headers=h).status_code == 204
    assert c.get("/frame/image", headers={"Authorization": f"Bearer {made['token']}"}).status_code == 401
    assert c.post("/admin/devices", json={"name": " "}, headers=h).status_code == 422


def test_settings_apply_immediately_and_persist(tmp_path):
    c = client(tmp_path)
    h = login(c, "alice")
    r = c.put("/admin/settings", headers=h, json={"allowed_emails": ["new@example.com"], "children": ["Zoé"], "slots": ["09:00", "18:30"]})
    assert r.status_code == 200
    assert c.get("/authors", headers=h).json() == ["Zoé"]
    assert c.post("/auth/google", json={"id_token": "kid"}).status_code == 403
    assert c.post("/auth/google", json={"id_token": "alice"}).status_code == 200  # admins are never locked out
    assert json.loads((tmp_path / "settings.json").read_text())["slots"] == ["09:00", "18:30"]
    again = client(tmp_path)  # restart
    assert again.get("/authors", headers=login(again, "alice")).json() == ["Zoé"]


def test_bad_settings_are_rejected_and_not_applied(tmp_path):
    c = client(tmp_path)
    h = login(c, "alice")
    assert c.put("/admin/settings", headers=h, json={"window_start": "23:00", "window_end": "06:00"}).status_code == 422
    assert c.put("/admin/settings", headers=h, json={"slots": ["abc"]}).status_code == 422
    assert c.put("/admin/settings", headers=h, json={"allowed_emails": ["nope"]}).status_code == 422
    s = c.get("/admin/overview", headers=h).json()["settings"]
    assert s["window_start"] == "06:00" and s["allowed_emails"] == ["kid@example.com"]


def test_log_is_reduced(tmp_path, monkeypatch):
    log = tmp_path / "access.log"
    log.write_text("\n".join(json.dumps(e) for e in [
        {"ts": 1.0, "status": 200, "duration": 0.01, "request": {"method": "GET", "uri": "/frame/image", "remote_ip": "1.2.3.4", "headers": {"User-Agent": ["esp"], "Authorization": ["secret"]}}},
        {"ts": 2.0, "status": 200, "duration": 0.02, "request": {"method": "GET", "uri": "/posts", "remote_ip": "1.2.3.4", "headers": {}}}]) + "\nnot json\n")
    monkeypatch.setenv("ATCHOU_ACCESS_LOG", str(log))
    c = client(tmp_path)
    h = login(c, "alice")
    rows = c.get("/admin/log?only=/frame", headers=h).json()
    assert len(rows) == 1 and rows[0]["ua"] == "esp" and "secret" not in json.dumps(rows)
    assert len(c.get("/admin/log", headers=h).json()) == 2


def test_web_app_is_served(tmp_path):
    c = client(tmp_path)
    assert "Atchou" in c.get("/web/").text and c.get("/web/app.js").status_code == 200
