"""Frame-facing API: device token auth, current image with ETag, battery report, next wake time."""

import hashlib
import random
import secrets

from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Callable

from fastapi import APIRouter, Depends, Header, HTTPException, Request, Response
from fastapi.responses import FileResponse

from . import db
from . import access, battery as lowbatt, calibration, imaging, panels, rotation, scheduler
from .config import Config

TS = "%Y-%m-%dT%H:%M:%SZ"


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def add_device(conn: db.Database, name: str) -> str:
    """Register a frame and return its token (shown once; only the hash is stored)."""
    token = secrets.token_urlsafe(32)
    cur = conn.execute("INSERT INTO devices (name, token_hash) VALUES (?, ?)", (name, hash_token(token)))
    access.mark_existing_shown(conn, cur.lastrowid)
    conn.commit()
    return token


def make_router(
    conn: db.Database,
    data_dir: Path,
    cfg: Config,
    now_fn: Callable[[], datetime],
    rng: random.Random,
) -> APIRouter:
    router = APIRouter(prefix="/frame")

    def device(authorization: str | None = Header(None)):
        scheme, _, token = (authorization or "").partition(" ")
        row = conn.execute("SELECT * FROM devices WHERE token_hash = ?", (hash_token(token),)).fetchone() if scheme.lower() == "bearer" else None
        if row is None:
            raise HTTPException(401, "jeton d’appareil invalide")
        return row

    def advance(dev, posts: list[dict], now: datetime) -> int | None:
        current = dev["current_post_id"]
        current_exists = any(p["id"] == current for p in posts)
        advanced_at = scheduler.parse_utc(dev["advanced_at"]) if dev["advanced_at"] else None
        due = advanced_at is None or now >= advanced_at + timedelta(minutes=cfg.min_wake_min)
        queue = scheduler.queued(posts, now, cfg)
        # Never change the picture at night, unless the current one was deleted or a post has an exact time.
        night_ok = scheduler.in_window(now, cfg) or (queue and scheduler.has_exact_time(queue[0]))
        if current_exists and not (due and night_ok):
            return current
        current = current if current_exists else None
        if not queue and current_exists and scheduler.slot_budget(posts, now, cfg) == 0:
            return current  # today's free slots are used up
        pick_id = queue[0]["id"] if queue else rotation.next_rotation_pick(conn, posts, current, now, cfg, rng, dev["id"])
        if pick_id is None:
            return current
        stamp = now.strftime(TS)
        conn.execute("UPDATE posts SET shown_at = COALESCE(shown_at, ?) WHERE id = ?", (stamp, pick_id))
        conn.execute("INSERT INTO post_shown (device_id, post_id, shown_at) VALUES (?, ?, ?)"
                     " ON CONFLICT(device_id, post_id) DO UPDATE SET shown_at = excluded.shown_at", (dev["id"], pick_id, stamp))
        conn.execute("UPDATE devices SET current_post_id = ?, advanced_at = ? WHERE id = ?", (pick_id, stamp, dev["id"]))
        for p in posts:
            if p["id"] == pick_id:
                p["shown_at"] = stamp
        return pick_id

    def expect(dev, wake: datetime):
        """Remembers when the frame was told to come back, to tell whether it is overdue."""
        conn.execute("UPDATE devices SET expected_wake = ? WHERE id = ?", (wake.strftime(TS), dev["id"]))

    @router.get("/image")
    def image(
        request: Request,
        dev=Depends(device),
        battery: float | None = None,
        battery_mv: int | None = None,
        format: str = "bin",
    ):
        if format not in ("bin", "png"):
            raise HTTPException(422, "le format doit être « bin » ou « png »")
        now = now_fn().astimezone(timezone.utc).replace(microsecond=0)
        conn.execute(
            "UPDATE devices SET last_seen = ?, battery_pct = COALESCE(?, battery_pct), battery_mv = COALESCE(?, battery_mv) WHERE id = ?",
            (now.strftime(TS), battery, battery_mv, dev["id"]),
        )
        if calibration.pattern_active(data_dir):
            expect(dev, now + timedelta(minutes=cfg.min_wake_min))
            conn.commit()
            return respond(request, format, calibration.pattern_file(data_dir, format), "calibration-pattern",
                           {"X-Next-Wake-At": (now + timedelta(minutes=cfg.min_wake_min)).strftime(TS),
                            "X-Server-Time": now.strftime(TS)})
        pct = battery if battery is not None else dev["battery_pct"]
        if pct is not None and 0 <= pct < lowbatt.CHARGE_BELOW:
            expect(dev, now + timedelta(hours=12))
            conn.commit()
            return respond(request, format, lambda: lowbatt.charge_bytes(format, pct), "low-battery",
                           {"X-Next-Wake-At": (now + timedelta(hours=12)).strftime(TS), "X-Server-Time": now.strftime(TS)})
        posts = access.posts_for_device(conn, dev["id"])
        post_id = advance(dev, posts, now)
        next_wake = scheduler.next_wake(now, posts, cfg)
        expect(dev, next_wake)
        conn.commit()
        headers = {
            "X-Next-Wake-At": next_wake.strftime(TS),
            "X-Server-Time": now.strftime(TS),
        }
        if post_id is None:
            return Response(status_code=204, headers=headers)

        path, version = panels.panel_file(data_dir, conn, post_id, format, cfg.tone)
        etag = f"{post_id}-{format}-{version}"
        if pct is not None and 0 <= pct < lowbatt.BADGE_BELOW:
            png, _ = panels.panel_file(data_dir, conn, post_id, "png", cfg.tone)
            return respond(request, format, lambda: lowbatt.apply(png, format, pct), etag + "-low", headers)
        return respond(request, format, path, etag, headers)

    def respond(request: Request, format: str, content, etag: str, headers: dict):
        """Answer 304 if the frame already has this image, else send a file or bytes (via a callable), turned if configured."""
        if cfg.frame_rotation % 360 not in (0, 180):
            raise HTTPException(500, "frame_rotation doit valoir 0 ou 180")
        flip = cfg.frame_rotation % 360 == 180 and not request.headers.get("x-handles-rotation")
        etag = f'"{etag}-r180"' if flip else f'"{etag}"'
        headers["ETag"] = etag
        if request.headers.get("if-none-match") == etag:
            return Response(status_code=304, headers=headers)
        media = "application/octet-stream" if format == "bin" else "image/png"
        if not flip and isinstance(content, Path):
            return FileResponse(content, media_type=media, headers=headers)
        data = content.read_bytes() if isinstance(content, Path) else content()
        if flip:
            data = imaging.flip_panel_buffer(data) if format == "bin" else imaging.flip_png(data)
        return Response(data, media_type=media, headers=headers)

    return router
