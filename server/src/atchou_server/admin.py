"""Admin API: frames, who may sign in, author suggestions, schedule settings, server stats and the access log.

Edited settings are saved to `settings.json` in the data dir and override config.toml, so they survive restarts.
`admin_emails` is deliberately not editable here (config only), so nobody can lock themselves out."""

import json
import os

from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel

from . import access, db, push
from . import frame
from .config import Config, _time

def _hhmm(t) -> str:
    return t.strftime("%H:%M")


def current_settings(cfg: Config) -> dict:
    return {
        "children": list(cfg.children),
        "allowed_emails": list(cfg.allowed_emails),
        "slots": [_hhmm(t) for t in cfg.slots],
        "window_start": _hhmm(cfg.window_start),
        "window_end": _hhmm(cfg.window_end),
        "busy_interval_min": cfg.busy_interval_min,
        "decay_half_life_days": cfg.decay_half_life_days,
    }


def apply_settings(cfg: Config, values: dict) -> None:
    """Validate and apply a (partial) settings dict to the live config. Raises ValueError on bad input."""
    if "children" in values:
        cfg.children = tuple(dict.fromkeys(n.strip() for n in values["children"] if n.strip()))
    if "allowed_emails" in values:
        emails = [e.strip().lower() for e in values["allowed_emails"] if e.strip()]
        if any("@" not in e for e in emails):
            raise ValueError("adresse e-mail invalide")
        cfg.allowed_emails = tuple(dict.fromkeys(emails))
    if "slots" in values:
        try:
            slots = sorted({_time(t) for t in values["slots"]})
        except ValueError:
            raise ValueError("heure invalide (format HH:MM)")
        if not slots:
            raise ValueError("au moins un créneau est nécessaire")
        cfg.slots = tuple(slots)
    for key in ("window_start", "window_end"):
        if key in values:
            try:
                setattr(cfg, key, _time(values[key]))
            except ValueError:
                raise ValueError("heure invalide (format HH:MM)")
    if cfg.window_start >= cfg.window_end:
        raise ValueError("la fenêtre doit commencer avant sa fin")
    if "busy_interval_min" in values:
        if not 5 <= int(values["busy_interval_min"]) <= 24 * 60:
            raise ValueError("l’intervalle doit être entre 5 minutes et 24 h")
        cfg.busy_interval_min = int(values["busy_interval_min"])
    if "decay_half_life_days" in values:
        if not 1 <= float(values["decay_half_life_days"]) <= 36500:
            raise ValueError("la demi-vie doit être entre 1 et 36 500 jours")
        cfg.decay_half_life_days = float(values["decay_half_life_days"])


def load_overrides(cfg: Config, path: Path) -> None:
    try:
        apply_settings(cfg, json.loads(path.read_text(encoding="utf-8")))
    except (OSError, ValueError, TypeError):
        pass


class SettingsUpdate(BaseModel):
    children: list[str] | None = None
    allowed_emails: list[str] | None = None
    slots: list[str] | None = None
    window_start: str | None = None
    window_end: str | None = None
    busy_interval_min: int | None = None
    decay_half_life_days: float | None = None


class Notification(BaseModel):
    title: str
    body: str
    # None sends to every user.
    email: str | None = None


class NewDevice(BaseModel):
    name: str


class DeviceUsers(BaseModel):
    emails: list[str]


def _dir_size(path: Path) -> int:
    return sum(f.stat().st_size for f in path.rglob("*") if f.is_file())


def read_log(path: Path, lines: int, only: str) -> list[dict]:
    """The last [lines] Caddy JSON access-log entries, reduced to what is useful (no headers except the user agent)."""
    try:
        with path.open("rb") as f:
            f.seek(0, os.SEEK_END)
            size = f.tell()
            f.seek(max(0, size - 512 * 1024))
            raw = f.read().decode("utf-8", "replace").splitlines()
    except OSError:
        return []
    out = []
    for line in reversed(raw):
        try:
            e = json.loads(line)
            req = e["request"]
        except (ValueError, KeyError, TypeError):
            continue
        uri = req.get("uri", "")
        if only and only not in uri:
            continue
        ua = (req.get("headers", {}).get("User-Agent") or [""])[0]
        out.append({"ts": e.get("ts"), "method": req.get("method"), "uri": uri, "status": e.get("status"),
                    "ip": req.get("remote_ip"), "ua": ua[:80], "ms": round(float(e.get("duration", 0)) * 1000)})
        if len(out) >= lines:
            break
    return out


def make_router(conn: db.Database, cfg: Config, data_dir: Path, require_user, now_fn, started, sender=None) -> APIRouter:
    router = APIRouter(prefix="/admin")
    log_path = Path(os.environ.get("ATCHOU_ACCESS_LOG", "/caddy-logs/access.log"))
    settings_file = data_dir / "settings.json"

    def is_admin(user) -> bool:
        return user is None or user["email"] in cfg.admin_emails

    def require_admin(user=Depends(require_user)):
        if not is_admin(user):
            raise HTTPException(403, "réservé aux administrateurs")
        return user

    @router.get("/me")
    def me(user=Depends(require_user)):
        return {"admin": is_admin(user)}

    @router.get("/overview", dependencies=[Depends(require_admin)])
    def overview():
        devices = [dict(r) for r in conn.execute(
            "SELECT id, name, created_at, last_seen, battery_pct, battery_mv, expected_wake, current_post_id FROM devices ORDER BY id")]
        for d in devices:
            d["users"] = [r["email"] for r in conn.execute(
                "SELECT email FROM device_users WHERE device_id = ? ORDER BY email", (d["id"],))]
        by_sender = [dict(r) for r in conn.execute(
            "SELECT CASE WHEN sender = '' THEN '—' ELSE sender END AS sender, COUNT(*) AS n FROM posts GROUP BY 1 ORDER BY n DESC")]
        count = lambda where="1": conn.execute(f"SELECT COUNT(*) FROM posts WHERE {where}").fetchone()[0]  # noqa: E731
        return {
            "devices": devices,
            "settings": current_settings(cfg),
            "admin_emails": list(cfg.admin_emails),
            "push_enabled": sender is not None,
            "push_users": {r["email"]: r["n"] for r in conn.execute(
                "SELECT email, COUNT(*) AS n FROM push_tokens GROUP BY email")},
            "log_available": log_path.is_file(),
            "log_readable": os.access(log_path, os.R_OK),
            "stats": {
                "posts": count(),
                "shown": count("shown_at IS NOT NULL"),
                "pinned": count("pinned = 1"),
                "by_sender": by_sender,
                "data_bytes": _dir_size(data_dir),
                "started_at": started.strftime("%Y-%m-%dT%H:%M:%SZ"),
                "now": now_fn().strftime("%Y-%m-%dT%H:%M:%SZ"),
            },
        }

    @router.post("/devices", status_code=201, dependencies=[Depends(require_admin)])
    def add_device(body: NewDevice):
        name = body.name.strip()
        if not name:
            raise HTTPException(422, "le nom est obligatoire")
        token = frame.add_device(conn, name)
        row = conn.execute("SELECT id FROM devices WHERE token_hash = ?", (frame.hash_token(token),)).fetchone()
        return {"id": row["id"], "name": name, "token": token}

    @router.put("/devices/{device_id}/users", dependencies=[Depends(require_admin)])
    def set_device_users(device_id: int, body: DeviceUsers):
        """Who sees this frame (and its pictures). Users assigned to no frame at all see every frame."""
        if conn.execute("SELECT 1 FROM devices WHERE id = ?", (device_id,)).fetchone() is None:
            raise HTTPException(404, "cadre introuvable")
        emails = list(dict.fromkeys(e.strip().lower() for e in body.emails if e.strip()))
        if any("@" not in e for e in emails):
            raise HTTPException(422, "adresse e-mail invalide")
        conn.execute("DELETE FROM device_users WHERE device_id = ?", (device_id,))
        for e in emails:
            conn.execute("INSERT INTO device_users (device_id, email) VALUES (?, ?)", (device_id, e))
        conn.commit()
        return {"id": device_id, "users": sorted(emails)}

    @router.delete("/devices/{device_id}", status_code=204, dependencies=[Depends(require_admin)])
    def revoke_device(device_id: int):
        if conn.execute("DELETE FROM devices WHERE id = ?", (device_id,)).rowcount == 0:
            raise HTTPException(404, "cadre introuvable")
        for table in ("device_users", "device_rotation", "post_shown"):
            conn.execute(f"DELETE FROM {table} WHERE device_id = ?", (device_id,))
        conn.commit()

    @router.put("/settings", dependencies=[Depends(require_admin)])
    def update_settings(body: SettingsUpdate):
        values = body.model_dump(exclude_none=True)
        before = current_settings(cfg)
        try:
            apply_settings(cfg, values)
        except ValueError as e:
            apply_settings(cfg, before)
            raise HTTPException(422, str(e))
        tmp = settings_file.with_suffix(".tmp")
        tmp.write_text(json.dumps(current_settings(cfg), indent=2), encoding="utf-8")
        tmp.replace(settings_file)
        return current_settings(cfg)

    @router.post("/notifications", status_code=201)
    def send_notification(body: Notification, admin=Depends(require_admin)):
        title, text = body.title.strip(), body.body.strip()
        email = body.email.strip().lower() if body.email else None
        if not title or not text:
            raise HTTPException(422, "le titre et le message sont obligatoires")
        if len(title) > 100 or len(text) > 500:
            raise HTTPException(422, "titre limité à 100 caractères, message à 500")
        if sender is None:
            raise HTTPException(503, "les notifications ne sont pas configurées sur ce serveur")
        sent, failed = push.deliver(conn, sender, title, text, email)
        cur = conn.execute(
            "INSERT INTO notifications (title, body, target_email, sent_by, sent, failed) VALUES (?,?,?,?,?,?)",
            (title, text, email, admin["email"] if admin else "", sent, failed))
        conn.commit()
        return {"id": cur.lastrowid, "sent": sent, "failed": failed}

    @router.get("/notifications", dependencies=[Depends(require_admin)])
    def notifications():
        return [dict(r) for r in conn.execute("SELECT * FROM notifications ORDER BY id DESC LIMIT 20")]

    @router.get("/log", dependencies=[Depends(require_admin)])
    def log(lines: int = Query(100, ge=1, le=500), only: str = Query("", max_length=40)):
        return read_log(log_path, lines, only)

    return router
