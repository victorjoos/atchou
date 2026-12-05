"""Deterministic quiet-day rotation: random cycles that are drawn once, stored, and then followed.

State: `cycles[0]` is what is left of the current cycle, the others are future cycles (kept ready so the
order can be shown ahead of time). A post is shown through the day queue first, then joins the future cycles.
"""

import json
import random

from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone

from . import db
from . import scheduler
from .config import Config

TS = "%Y-%m-%dT%H:%M:%SZ"
MIN_CYCLES = 2  # the current cycle and the next one


@dataclass
class State:
    cycles: list[list[int]] = field(default_factory=list)
    # Posts already offered to the cycles: a post that was dropped from a cycle by chance is not re-added.
    known: list[int] = field(default_factory=list)

    def copy(self) -> "State":
        return State([list(c) for c in self.cycles], list(self.known))


def load(conn: db.Database, device_id: int | None = None) -> State:
    """Each frame has its own rotation; the single shared state of older installs seeds the first load."""
    row = None
    if device_id is not None:
        row = conn.execute("SELECT data FROM device_rotation WHERE device_id = ?", (device_id,)).fetchone()
    if row is None:
        row = conn.execute("SELECT data FROM rotation_state WHERE id = 1").fetchone()
    return State(**json.loads(row["data"])) if row else State()


def save(conn: db.Database, state: State, device_id: int | None = None) -> None:
    data = json.dumps({"cycles": state.cycles, "known": state.known})
    if device_id is None:
        conn.execute(
            "INSERT INTO rotation_state (id, data) VALUES (1, ?) ON CONFLICT(id) DO UPDATE SET data = excluded.data", (data,))
    else:
        conn.execute(
            "INSERT INTO device_rotation (device_id, data) VALUES (?, ?) ON CONFLICT(device_id) DO UPDATE SET data = excluded.data",
            (device_id, data))


def eligible(posts: list[dict]) -> dict[int, dict]:
    return {p["id"]: p for p in posts if p["shown_at"] and not p["exclude_from_rotation"]}


def draw_cycle(elig: dict[int, dict], last_id: int | None, now: datetime, cfg: Config, rng: random.Random) -> list[int]:
    ids = [i for i in sorted(elig) if rng.random() < scheduler.keep_probability(elig[i], now, cfg)]
    if not ids and elig:
        ids = [rng.choice(sorted(elig))]
    rng.shuffle(ids)
    if len(ids) > 1 and ids[0] == last_id:
        j = rng.randrange(1, len(ids))
        ids[0], ids[j] = ids[j], ids[0]
    return ids


def _insert(cycle: list[int], post_id: int) -> None:
    # The "random" place only depends on the cycle itself, so the schedule shown ahead is what really happens.
    cycle.insert(int(random.Random(f"{post_id}:{cycle}").random() * (len(cycle) + 1)), post_id)


def sync(state: State, elig: dict[int, dict]) -> None:
    """Follow deletions, exclusions and pins; new posts join the future cycles at (reproducible) random places."""
    state.cycles = [[i for i in c if i in elig] for c in state.cycles]
    state.known = [i for i in state.known if i in elig]
    future = state.cycles[1:]
    new = [i for i in sorted(elig) if i not in state.known]
    pinned = [i for i in sorted(elig) if elig[i]["pinned"]]
    for i in dict.fromkeys(new + pinned):
        for c in future:
            if i not in c:
                _insert(c, i)
    state.known += new


def ensure(state: State, elig: dict[int, dict], need: int, now: datetime, cfg: Config, rng: random.Random,
           current_id: int | None = None) -> None:
    """Draw future cycles until there are [need] pictures ahead (and at least the current and the next cycle)."""
    state.cycles = [c for c in state.cycles if c]
    for _ in range(100):
        if not elig or (sum(len(c) for c in state.cycles) >= need and len(state.cycles) >= MIN_CYCLES):
            break
        last = state.cycles[-1][-1] if state.cycles else current_id
        state.cycles.append(draw_cycle(elig, last, now, cfg, rng))
    state.known = list(dict.fromkeys(state.known + sorted(elig)))


def pop(state: State, avoid: int | None = None) -> int | None:
    """Take the next picture of the current cycle, preferably not [avoid] (what the frame shows now)."""
    state.cycles = [c for c in state.cycles if c]
    if not state.cycles:
        return None
    first = state.cycles[0]
    if first[0] == avoid and len(first) > 1:
        first[0], first[1] = first[1], first[0]
    return first.pop(0)


def next_rotation_pick(conn: db.Database, posts: list[dict], current_id: int | None, now: datetime,
                       cfg: Config, rng: random.Random, device_id: int | None = None) -> int | None:
    state, elig = load(conn, device_id), eligible(posts)
    sync(state, elig)
    ensure(state, elig, 1, now, cfg, rng, current_id)
    pick = pop(state, current_id)
    save(conn, state, device_id)
    return pick


def plan(conn: db.Database, posts: list[dict], current_id: int | None, now: datetime, cfg: Config,
         rng: random.Random, days: int, limit: int = 200, first_wake: datetime | None = None,
         device_id: int | None = None) -> list[dict]:
    """The pictures the frame will show in the next [days], in order, with the time of each.

    [first_wake] is when the frame was told to come back; the frame cannot show anything sooner."""
    state, elig = load(conn, device_id), eligible(posts)
    sync(state, elig)
    ensure(state, elig, len(cfg.slots) * days + len(posts), now, cfg, rng, current_id)
    save(conn, state, device_id)

    sim = [dict(p) for p in posts]
    by_id = {p["id"]: p for p in sim}
    st = state.copy()
    out: list[dict] = []
    t, end, last = now, now + timedelta(days=days), current_id
    first = True
    while len(out) < limit:
        wake = first_wake if first and first_wake and first_wake > now else scheduler.next_wake(t, sim, cfg)
        first = False
        if wake >= end:
            break
        queue = scheduler.queued(sim, wake, cfg)
        if not queue and last is not None and scheduler.slot_budget(sim, wake, cfg) == 0:
            t = wake
            continue
        if queue:
            pick, kind = queue[0]["id"], "queue"
        else:
            sync(st, eligible(sim))  # pictures shown through the queue join the next cycles
            pick, kind = pop(st, last), "rotation"
            if pick is None:
                break
        by_id[pick]["shown_at"] = wake.strftime(TS)
        out.append({"at": wake.astimezone(timezone.utc).strftime(TS), "post_id": pick, "kind": kind})
        t, last = wake, pick
    return out
