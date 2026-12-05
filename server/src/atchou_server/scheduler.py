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


def waiting(post: dict) -> bool:
    """Still to be shown: never shown, or shown before the day it was dated for (a dated post is shown on its day)."""
    if not post.get("shown_at"):
        return True
    return bool(post.get("show_on")) and post["shown_at"][:10] < post["show_on"][:10]


def dated_counts(posts: list[dict]) -> dict[date, int]:
    """How many posts are explicitly dated for each day. They take that many of the day's default slots
    (a day with more dated posts than slots shows them all); undated posts only get the slots left over."""
    out: dict[date, int] = {}
    for p in posts:
        if p.get("show_on"):
            d = date.fromisoformat(p["show_on"][:10])
            out[d] = out.get(d, 0) + 1
    return out


def next_slot(after: datetime, cfg: Config, taken: dict[date, int] = {}) -> datetime:  # noqa: B006 - never mutated
    """First free default rotation slot strictly after [after]: the first slots of a day go to its dated posts."""
    day = after.astimezone(cfg.tz).date()
    while True:
        for s in sorted(cfg.slots)[taken.get(day, 0):]:
            slot = _at(day, s, cfg)
            if slot > after:
                return slot
        day += timedelta(days=1)


def slot_budget(posts: list[dict], now: datetime, cfg: Config) -> int:
    """Undated pictures (queue or rotation) that may still go on screen today: one per free slot that has come,
    so a missed slot is never made up for with extra pictures."""
    day = now.astimezone(cfg.tz).date()
    free = sorted(cfg.slots)[dated_counts(posts).get(day, 0):]
    passed = sum(1 for s in free if _at(day, s, cfg) <= now + TOLERANCE)
    shown = sum(1 for p in posts if p.get("shown_at") and parse_utc(p["shown_at"]).astimezone(cfg.tz).date() == day
                and (p.get("show_on") or "")[:10] != day.isoformat())
    return max(0, passed - shown)


def planned(posts: list[dict], cfg: Config) -> dict[int, datetime]:
    """When each post is meant to appear, independent of the current time. Priority:

    1. An exact time (`show_on` with a time) is used as is.
    2. A day only: on its day, the default slots if no other post of that day has a time and they are
       not more than the slots; otherwise spread evenly over the display window, around the exact times.
    3. No date: the first default slot not on a day claimed by a dated post, one post per slot.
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
    exact_by_day: dict[date, list[datetime]] = {}
    for p in posts:
        if has_exact_time(p):
            exact_by_day.setdefault(date.fromisoformat(p["show_on"][:10]), []).append(out[p["id"]])
    slots = sorted(cfg.slots)
    for day, group in by_day.items():
        group = sorted(group, key=lambda p: p["id"])
        start, end = _at(day, cfg.window_start, cfg), _at(day, cfg.window_end, cfg)
        anchors = sorted(exact_by_day.get(day, []))
        if not anchors and len(group) <= len(slots):
            for p, s in zip(group, slots):
                out[p["id"]] = _at(day, s, cfg)
        elif not anchors:
            for i, p in enumerate(group):
                out[p["id"]] = start + (end - start) * (i + 0.5) / len(group)
        else:
            points = sorted([start, end] + anchors)
            for p in group:  # largest gap between the times already taken gets the next post
                lo, hi = max(zip(points, points[1:]), key=lambda g: g[1] - g[0])
                out[p["id"]] = lo + (hi - lo) / 2
                points = sorted(points + [out[p["id"]]])
    taken, last = dated_counts(posts), None
    for p in sorted(free, key=lambda p: p["id"]):
        after = parse_utc(p["created_at"])
        slot = next_slot(max(after, last) if last else after, cfg, taken)
        out[p["id"]], last = slot, slot
    return out


def in_window(now: datetime, cfg: Config) -> bool:
    t = now.astimezone(cfg.tz).time()
    return cfg.window_start <= t < cfg.window_end


def queued(posts: list[dict], now: datetime, cfg: Config) -> list[dict]:
    """Not-yet-shown posts whose planned time has come, in planned order. Undated posts are limited to
    the free slots of the day (see [slot_budget]); dated ones are always due on their day."""
    when = planned([p for p in posts if "id" in p], cfg)
    due = sorted((p for p in posts if waiting(p) and when[p["id"]] <= now + TOLERANCE), key=lambda p: (when[p["id"]], p["id"]))
    budget = slot_budget(posts, now, cfg)
    out = []
    for p in due:
        if p.get("show_on"):
            out.append(p)
        elif budget > 0:
            out.append(p)
            budget -= 1
    return out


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
    candidates = [next_slot(now, cfg, dated_counts(posts))]

    if queued(posts, now, cfg):  # overdue posts left over: come back soon, inside the window
        busy = now + timedelta(minutes=cfg.busy_interval_min)
        local = busy.astimezone(cfg.tz)
        if local.time() >= cfg.window_end:
            busy = _at(local.date() + timedelta(days=1), cfg.window_start, cfg)
        elif local.time() < cfg.window_start:
            busy = _at(local.date(), cfg.window_start, cfg)
        candidates.append(busy)

    when = planned(posts, cfg)
    candidates += [when[p["id"]] for p in posts if waiting(p) and when[p["id"]] > now + TOLERANCE]

    wake = min(candidates)
    return min(max(wake, now + timedelta(minutes=cfg.min_wake_min)), now + timedelta(minutes=cfg.max_wake_min))
