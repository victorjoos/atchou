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


def _png():
    import io
    from PIL import Image
    buf = io.BytesIO()
    Image.new("RGB", (80, 48), (200, 0, 0)).save(buf, format="PNG")
    return {"image": ("a.png", buf.getvalue(), "image/png")}


def test_users_only_see_and_target_their_frames(tmp_path):
    c = client(tmp_path)
    boss, kid = login(c, "alice"), login(c, "kid")
    a = c.post("/admin/devices", json={"name": "salon"}, headers=boss).json()
    b = c.post("/admin/devices", json={"name": "chambre"}, headers=boss).json()
    assert [f["id"] for f in c.get("/frames", headers=kid).json()] == [a["id"], b["id"]]  # nothing assigned: all
    assert c.put(f"/admin/devices/{b['id']}/users", json={"emails": ["Kid@example.com"]}, headers=boss).json()["users"] == ["kid@example.com"]
    assert c.put(f"/admin/devices/{b['id']}/users", json={"emails": ["nope"]}, headers=boss).status_code == 422
    assert c.put("/admin/devices/99/users", json={"emails": []}, headers=boss).status_code == 404
    assert [f["id"] for f in c.get("/frames", headers=kid).json()] == [b["id"]]
    assert len(c.get("/frames", headers=boss).json()) == 2  # an admin assigned to nothing sees all

    for_a = c.post("/posts", files=_png(), data={"frames": json.dumps([a["id"]])}, headers=boss).json()
    for_all = c.post("/posts", files=_png(), headers=boss).json()
    assert for_a["frames"] == [a["id"]] and for_all["frames"] is None
    # The restricted user cannot target a frame they are not assigned to; the default is their frames.
    assert c.post("/posts", files=_png(), data={"frames": json.dumps([a["id"]])}, headers=kid).status_code == 422
    mine = c.post("/posts", files=_png(), headers=kid).json()
    assert mine["frames"] == [b["id"]]

    ids = lambda h: {p["id"] for p in c.get("/posts", headers=h).json()}  # noqa: E731
    assert ids(kid) == {for_all["id"], mine["id"]}
    assert ids(boss) == {for_a["id"], for_all["id"], mine["id"]}
    assert c.get(f"/posts/{for_a['id']}", headers=kid).status_code == 404
    assert c.delete(f"/posts/{for_a['id']}", headers=kid).status_code == 404
    assert c.patch(f"/posts/{for_all['id']}", json={"frames": [b["id"]]}, headers=kid).json()["frames"] == [b["id"]]
    assert [f["id"] for f in c.get("/frame-status", headers=kid).json()] == [b["id"]]
    # Admins are filtered like anyone else once assigned, to test the regular-user experience.
    c.put(f"/admin/devices/{a['id']}/users", json={"emails": ["boss@example.com"]}, headers=boss)
    assert [f["id"] for f in c.get("/frames", headers=boss).json()] == [a["id"]]
    assert ids(boss) == {for_a["id"]}


def test_each_frame_only_shows_its_posts(tmp_path):
    from datetime import datetime, timedelta, timezone
    claims = {"alice": {"email": "boss@example.com", "email_verified": True, "name": "Boss B"}}
    c = TestClient(create_app(tmp_path, config=Config(**CFG), google_verifier=lambda t, cid: claims[t],
                              now_fn=lambda: datetime.now(timezone.utc) + timedelta(days=1, hours=12)))
    boss = login(c, "alice")
    a = c.post("/admin/devices", json={"name": "salon"}, headers=boss).json()
    b = c.post("/admin/devices", json={"name": "chambre"}, headers=boss).json()
    only_a = c.post("/posts", files=_png(), data={"frames": json.dumps([a["id"]])}, headers=boss).json()
    auth = lambda d: {"Authorization": f"Bearer {d['token']}"}  # noqa: E731
    assert c.get("/frame/image?format=png", headers=auth(b)).status_code == 204
    assert c.get("/frame/image?format=png", headers=auth(a)).status_code == 200
    assert c.get(f"/schedule?frame={b['id']}", headers=boss).json()["items"] == []
    assert [p["id"] for p in c.get(f"/posts?frame={a['id']}", headers=boss).json()] == [only_a["id"]]
    assert c.get(f"/posts?frame={b['id']}", headers=boss).json() == []
    assert c.get("/posts?frame=999", headers=boss).status_code == 404
