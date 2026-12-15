"""Push notifications through Firebase Cloud Messaging (HTTP v1).

Devices register their FCM token for the signed-in user; the admin API sends to one user or to everyone.
Sending needs a Firebase service-account JSON (`ATCHOU_FCM_SERVICE_ACCOUNT` or `[push] service_account`)."""

import json
from pathlib import Path

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field

from . import db
from .config import Config

SCOPE = "https://www.googleapis.com/auth/firebase.messaging"


class FcmSender:
    """Sends one notification to one device token. `send` returns "ok", "invalid" (token is dead) or "error"."""

    def __init__(self, service_account_file: str):
        from google.oauth2 import service_account

        path = Path(service_account_file)
        self.project_id = json.loads(path.read_text(encoding="utf-8"))["project_id"]
        self._creds = service_account.Credentials.from_service_account_file(str(path), scopes=[SCOPE])

    def send(self, token: str, title: str, body: str) -> str:
        import requests
        from google.auth.transport.requests import Request

        if not self._creds.valid:
            self._creds.refresh(Request())
        try:
            r = requests.post(
                f"https://fcm.googleapis.com/v1/projects/{self.project_id}/messages:send",
                headers={"Authorization": f"Bearer {self._creds.token}"},
                json={"message": {"token": token, "notification": {"title": title, "body": body}}},
                timeout=10,
            )
        except requests.RequestException:
            return "error"
        if r.ok:
            return "ok"
        return "invalid" if r.status_code == 404 or "UNREGISTERED" in r.text else "error"


def make_sender(cfg: Config):
    """The configured FCM sender, or None when push is not set up (or the credentials are unreadable)."""
    if not cfg.fcm_service_account:
        return None
    try:
        return FcmSender(cfg.fcm_service_account)
    except (OSError, ValueError, KeyError):
        return None


def deliver(conn: db.Database, sender, title: str, body: str, email: str | None) -> tuple[int, int]:
    """Send to every token of [email] (everyone when None); dead tokens are forgotten. Returns (sent, failed)."""
    rows = conn.execute("SELECT token FROM push_tokens" + ("" if email is None else " WHERE email = ?"),
                        () if email is None else (email,)).fetchall()
    sent = failed = 0
    for r in rows:
        result = sender.send(r["token"], title, body)
        if result == "ok":
            sent += 1
        else:
            failed += 1
            if result == "invalid":
                conn.execute("DELETE FROM push_tokens WHERE token = ?", (r["token"],))
    conn.commit()
    return sent, failed


class Registration(BaseModel):
    token: str = Field(min_length=1, max_length=4096)


def make_router(conn: db.Database, require_user) -> APIRouter:
    router = APIRouter(prefix="/push")

    @router.put("/token", status_code=204)
    def register(body: Registration, user=Depends(require_user)):
        """Remember this device for the signed-in user (a token moves to whoever registered it last)."""
        conn.execute(
            "INSERT INTO push_tokens (token, email) VALUES (?, ?) ON CONFLICT(token) DO UPDATE SET"
            " email = excluded.email, updated_at = strftime('%Y-%m-%dT%H:%M:%SZ','now')",
            (body.token, user["email"] if user else ""))
        conn.commit()

    @router.delete("/token", status_code=204)
    def unregister(body: Registration, user=Depends(require_user)):
        conn.execute("DELETE FROM push_tokens WHERE token = ?", (body.token,))
        conn.commit()

    return router
