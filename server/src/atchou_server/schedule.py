"""Upcoming schedule for the app: which pictures the frame will show next, in order, and when."""

import random
import sqlite3
from datetime import datetime, timedelta, timezone
from typing import Callable

from fastapi import APIRouter, Depends, Query

from . import rotation, scheduler
from .config import Config


# Wake-ups drift, so a frame is only reported late after this long.
OVERDUE_GRACE_MIN = 30


def make_router(conn: sqlite3.Connection, cfg: Config, now_fn: Callable[[], datetime], rng: random.Random, require_user) -> APIRouter:
    router = APIRouter()

    @router.get("/schedule", dependencies=[Depends(require_user)])
    def schedule(days: int = Query(7, ge=1, le=30)):
        now = now_fn().astimezone(timezone.utc).replace(microsecond=0)
        posts = [dict(r) for r in conn.execute("SELECT * FROM posts")]
        dev = conn.execute("SELECT current_post_id, expected_wake FROM devices ORDER BY id LIMIT 1").fetchone()
        current = dev["current_post_id"] if dev and any(p["id"] == dev["current_post_id"] for p in posts) else None
        first_wake = scheduler.parse_utc(dev["expected_wake"]) if dev and dev["expected_wake"] else None
        items = rotation.plan(conn, posts, current, now, cfg, rng, days, first_wake=first_wake)
        conn.commit()
        return {"current": current, "items": items}

    @router.get("/frame-status", dependencies=[Depends(require_user)])
    def frame_status():
        """Last contact and battery of each frame; `online` is false once it is overdue by more than the grace period."""
        now = now_fn().astimezone(timezone.utc).replace(microsecond=0)
        out = []
        for r in conn.execute("SELECT name, last_seen, battery_pct, expected_wake FROM devices ORDER BY id"):
            # Frames seen before the wake time was recorded are expected back within the longest sleep.
            due = r["expected_wake"] or (r["last_seen"] and (scheduler.parse_utc(r["last_seen"]) + timedelta(minutes=cfg.max_wake_min)).strftime("%Y-%m-%dT%H:%M:%SZ"))
            overdue = due is not None and now > scheduler.parse_utc(due) + timedelta(minutes=OVERDUE_GRACE_MIN)
            out.append({"name": r["name"], "last_seen": r["last_seen"], "battery_pct": r["battery_pct"],
                        "expected_wake": due, "online": r["last_seen"] is not None and not overdue})
        return out

    return router
