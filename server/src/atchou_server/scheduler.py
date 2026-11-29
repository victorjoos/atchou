"""Pure scheduling logic: day queue, rotation pool and next wake time."""

from datetime import date, datetime, timedelta, timezone

from .config import Config


def parse_utc(value: str) -> datetime:
    return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)


# A frame that wakes a little before its planned time should still show the post.
TOLERANCE = timedelta(minutes=5)


def valid_show_on(value: str) -> bool:
    """`AAAA-MM-JJ` (a day) or `AAAA-MM-JJTHH:MM` (an exact local time)."""
    try:
        datetime.fromisoformat(value) if "T" in value else date.fromisoformat(value)
        return True
    except ValueError:
        return False


def has_exact_time(post: dict) -> bool:
    return "T" in (post.get("show_on") or "")


def effective_day(post: dict, cfg: Config) -> date:
    """Day the post is meant to be shown (default: the local day it was sent)."""
    if post.get("show_on"):
        return date.fromisoformat(post["show_on"][:10])
    return parse_utc(post["created_at"]).astimezone(cfg.tz).date()


def next_slot(after: datetime, cfg: Config) -> datetime:
    """First default rotation slot strictly after [after]."""
    day = after.astimezone(cfg.tz).date()
    while True:
        for s in sorted(cfg.slots):
            slot = _at(day, s, cfg)
            if slot > after:
                return slot
        day += timedelta(days=1)


def planned(posts: list[dict], cfg: Config) -> dict[int, datetime]:
    """When each post is meant to appear, independent of the current time.

    - An exact time (`show_on` with a time) is used as is.
    - A day only: the posts of that day share the display window in equal parts.
    - No date: the default rotation slots, one post per slot, in posting order.
    """
    out: dict[int, datetime] = {}
    by_day: dict[date, list[dict]] = {}
    free: list[dict] = []
    for p in posts:
        if has_exact_time(p):
            out[p["id"]] = datetime.fromisoformat(p["show_on"]).replace(tzinfo=cfg.tz).astimezone(timezone.utc)
        elif p.get("show_on"):
            by_day.setdefault(date.fromisoformat(p["show_on"]), []).append(p)
        else:
            free.append(p)
    for day, group in by_day.items():
        start, end = _at(day, cfg.window_start, cfg), _at(day, cfg.window_end, cfg)
        for i, p in enumerate(sorted(group, key=lambda p: p["id"])):
            out[p["id"]] = start + (end - start) * (i + 0.5) / len(group)
    last = None
    for p in sorted(free, key=lambda p: p["id"]):
        after = parse_utc(p["created_at"])
        slot = next_slot(max(after, last) if last else after, cfg)
        out[p["id"]], last = slot, slot
    return out


def in_window(now: datetime, cfg: Config) -> bool:
    t = now.astimezone(cfg.tz).time()
    return cfg.window_start <= t < cfg.window_end


def queued(posts: list[dict], now: datetime, cfg: Config) -> list[dict]:
    """Not-yet-shown posts whose planned time has come, in planned order."""
    when = planned([p for p in posts if "id" in p], cfg)
    due = [p for p in posts if not p["shown_at"] and when[p["id"]] <= now + TOLERANCE]
    return sorted(due, key=lambda p: (when[p["id"]], p["id"]))


def keep_probability(post: dict, now: datetime, cfg: Config) -> float:
    """Chance for a post to be part of a new rotation cycle; pinned posts are always in."""
    if post["pinned"]:
        return 1.0
    age_days = max(0.0, (now.astimezone(cfg.tz).date() - effective_day(post, cfg)).days)
    return 0.5 ** (age_days / cfg.decay_half_life_days)


def _at(day: date, t, cfg: Config) -> datetime:
    return datetime.combine(day, t, tzinfo=cfg.tz).astimezone(timezone.utc)


def next_wake(now: datetime, posts: list[dict], cfg: Config) -> datetime:
    """When the frame should wake next, clamped to [min_wake, max_wake] from now."""
    candidates = [next_slot(now, cfg)]

    if queued(posts, now, cfg):  # overdue posts left over: come back soon, inside the window
        busy = now + timedelta(minutes=cfg.busy_interval_min)
        local = busy.astimezone(cfg.tz)
        if local.time() >= cfg.window_end:
            busy = _at(local.date() + timedelta(days=1), cfg.window_start, cfg)
        elif local.time() < cfg.window_start:
            busy = _at(local.date(), cfg.window_start, cfg)
        candidates.append(busy)

    when = planned(posts, cfg)
    candidates += [when[p["id"]] for p in posts if not p["shown_at"] and when[p["id"]] > now + TOLERANCE]

    wake = min(candidates)
    return min(max(wake, now + timedelta(minutes=cfg.min_wake_min)), now + timedelta(minutes=cfg.max_wake_min))
