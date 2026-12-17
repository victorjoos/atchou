"""Which frames a post is for, and which frames and posts a signed-in user may see.

A post's `frames` is a JSON list of device ids, or NULL for every frame. A user assigned to some frames
only sees those frames and the posts sent to them; a user assigned to none sees all (admins included, so an admin can test as a regular user)."""

import json

from . import db


def parse_frames(raw) -> list[int] | None:
    return None if raw is None else [int(i) for i in json.loads(raw)]


def all_frame_ids(conn: db.Database) -> list[int]:
    return [r["id"] for r in conn.execute("SELECT id FROM devices ORDER BY id")]


def user_frame_ids(conn: db.Database, cfg, user) -> list[int]:
    """Frames [user] may see (all of them when auth is off or when nothing is assigned)."""
    everything = all_frame_ids(conn)
    if user is None:
        return everything
    mine = {r["device_id"] for r in conn.execute("SELECT device_id FROM device_users WHERE email = ?", (user["email"],))}
    return [i for i in everything if i in mine] or everything


def post_visible(post, allowed: list[int]) -> bool:
    frames = parse_frames(post["frames"])
    return frames is None or bool(set(frames) & set(allowed))


def targets(conn: db.Database, allowed: list[int], chosen) -> str | None:
    """The JSON `frames` value to store for [chosen] ids (None or empty = all the user's frames).

    NULL (every frame, including future ones) is only stored when the user may see every frame."""
    ids = list(dict.fromkeys(int(i) for i in chosen)) if chosen else []
    if any(i not in allowed for i in ids):
        raise ValueError("cadre inconnu ou non autorisé")
    if not ids:
        return None if set(allowed) == set(all_frame_ids(conn)) else json.dumps(sorted(allowed))
    return None if set(ids) == set(all_frame_ids(conn)) else json.dumps(sorted(ids))


def without_frames(conn: db.Database, raw, removed: list[int]) -> list[int]:
    """The explicit frame ids left on a post (stored as [raw]) once [removed] are taken off it; empty means nobody has it."""
    frames = all_frame_ids(conn) if parse_frames(raw) is None else parse_frames(raw)
    return sorted(i for i in frames if i not in removed)


def posts_for_device(conn: db.Database, device_id: int) -> list[dict]:
    """The posts meant for this frame, with `shown_at` as seen by this frame."""
    shown = {r["post_id"]: r["shown_at"] for r in conn.execute("SELECT post_id, shown_at FROM post_shown WHERE device_id = ?", (device_id,))}
    out = []
    for r in conn.execute("SELECT * FROM posts"):
        p = dict(r)
        frames = parse_frames(p["frames"])
        if frames is not None and device_id not in frames:
            continue
        p["shown_at"] = shown.get(p["id"])
        out.append(p)
    return out


def mark_existing_shown(conn: db.Database, device_id: int) -> None:
    """A frame starts out with everything already shown elsewhere in its rotation, not queued again."""
    conn.execute("INSERT OR IGNORE INTO post_shown (device_id, post_id, shown_at)"
                 " SELECT ?, id, shown_at FROM posts WHERE shown_at IS NOT NULL", (device_id,))
