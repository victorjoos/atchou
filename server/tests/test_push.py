from fastapi.testclient import TestClient

from atchou_server.app import create_app
from atchou_server.config import Config

CFG = dict(google_client_id="cid", allowed_emails=("kid@example.com", "mom@example.com"), admin_emails=("boss@example.com",))
CLAIMS = {"boss": {"email": "boss@example.com", "email_verified": True, "name": "Boss B"},
          "kid": {"email": "kid@example.com", "email_verified": True, "name": "Kid K"},
          "mom": {"email": "mom@example.com", "email_verified": True, "name": "Mom M"}}


class FakeSender:
    def __init__(self):
        self.calls, self.dead = [], set()

    def send(self, token, title, body):
        self.calls.append((token, title, body))
        return "invalid" if token in self.dead else "ok"


def make(tmp_path, sender):
    return TestClient(create_app(tmp_path, config=Config(**CFG), google_verifier=lambda t, cid: CLAIMS[t], push_sender=sender))


def login(c, who):
    return {"Authorization": "Bearer " + c.post("/auth/google", json={"id_token": who}).json()["token"]}


def test_send_to_everyone_or_one_user(tmp_path):
    fake = FakeSender()
    c = make(tmp_path, fake)
    boss, kid, mom = login(c, "boss"), login(c, "kid"), login(c, "mom")
    assert c.put("/push/token", json={"token": "t-kid"}, headers=kid).status_code == 204
    c.put("/push/token", json={"token": "t-kid2"}, headers=kid)
    c.put("/push/token", json={"token": "t-mom"}, headers=mom)
    assert c.put("/push/token", json={"token": "t-mom"}).status_code == 401

    r = c.post("/admin/notifications", json={"title": "Hi", "body": "All", "email": None}, headers=boss)
    assert r.status_code == 201 and r.json()["sent"] == 3
    fake.calls.clear()
    r = c.post("/admin/notifications", json={"title": "Hi", "body": "You", "email": "Mom@example.com"}, headers=boss)
    assert r.json()["sent"] == 1 and [x[0] for x in fake.calls] == ["t-mom"]
    assert [n["target_email"] for n in c.get("/admin/notifications", headers=boss).json()] == ["mom@example.com", None]
    assert c.get("/admin/overview", headers=boss).json()["push_users"] == {"kid@example.com": 2, "mom@example.com": 1}


def test_token_moves_to_last_user_and_dead_tokens_are_pruned(tmp_path):
    fake = FakeSender()
    c = make(tmp_path, fake)
    boss, kid, mom = login(c, "boss"), login(c, "kid"), login(c, "mom")
    c.put("/push/token", json={"token": "shared"}, headers=kid)
    c.put("/push/token", json={"token": "shared"}, headers=mom)
    c.put("/push/token", json={"token": "dead"}, headers=kid)
    fake.dead.add("dead")
    r = c.post("/admin/notifications", json={"title": "t", "body": "b", "email": "kid@example.com"}, headers=boss).json()
    assert (r["sent"], r["failed"]) == (0, 1)
    assert c.get("/admin/overview", headers=boss).json()["push_users"] == {"mom@example.com": 1}
    c.request("DELETE", "/push/token", json={"token": "shared"}, headers=mom)
    assert c.get("/admin/overview", headers=boss).json()["push_users"] == {}


def test_admin_only_validation_and_unconfigured(tmp_path):
    c = make(tmp_path, FakeSender())
    boss, kid = login(c, "boss"), login(c, "kid")
    assert c.post("/admin/notifications", json={"title": "a", "body": "b"}, headers=kid).status_code == 403
    assert c.post("/admin/notifications", json={"title": " ", "body": "b"}, headers=boss).status_code == 422
    assert c.post("/admin/notifications", json={"title": "a", "body": "x" * 501}, headers=boss).status_code == 422
    off = make(tmp_path / "off", None)
    h = login(off, "boss")
    assert off.get("/admin/overview", headers=h).json()["push_enabled"] is False
    assert off.post("/admin/notifications", json={"title": "a", "body": "b"}, headers=h).status_code == 503
