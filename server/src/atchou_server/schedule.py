"""Upcoming schedule for the app: which pictures the frame will show next, in order, and when."""

import random
import sqlite3
from datetime import datetime, timezone
from typing import Callable

from fastapi import APIRouter, Depends, Query

from . import rotation
from .config import Config


def make_router(conn: sqlite3.Connection, cfg: Config, now_fn: Callable[[], datetime], rng: random.Random, require_user) -> APIRouter:
    router = APIRouter()

    @router.get("/schedule", dependencies=[Depends(require_user)])
    def schedule(days: int = Query(7, ge=1, le=30)):
        now = now_fn().astimezone(timezone.utc).replace(microsecond=0)
        posts = [dict(r) for r in conn.execute("SELECT * FROM posts")]
        dev = conn.execute("SELECT current_post_id FROM devices WHERE current_post_id IS NOT NULL ORDER BY id LIMIT 1").fetchone()
        current = dev["current_post_id"] if dev and any(p["id"] == dev["current_post_id"] for p in posts) else None
        items = rotation.plan(conn, posts, current, now, cfg, rng, days)
        conn.commit()
        return {"current": current, "items": items}

    return router
