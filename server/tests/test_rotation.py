import io
import random
from datetime import datetime, timezone
from zoneinfo import ZoneInfo

from fastapi.testclient import TestClient
from PIL import Image

from atchou_server import db, frame, rotation, scheduler
from atchou_server.app import create_app
from atchou_server.config import Config

CFG = Config()
BRU = ZoneInfo("Europe/Brussels")


def local(y, mo, d, h=0, mi=0):
    return datetime(y, mo, d, h, mi, tzinfo=BRU).astimezone(timezone.utc)


def post(id, created, shown="2026-12-01T10:00:00Z", pinned=False, excluded=False, show_on=None):
    return {"id": id, "created_at": created.strftime("%Y-%m-%dT%H:%M:%SZ"), "show_on": show_on,
            "shown_at": shown, "pinned": pinned, "exclude_from_rotation": excluded}


def test_keep_probability_decays_and_pins_are_always_in():
    now = local(2027, 12, 3, 10)
    old, recent = post(1, local(2026, 12, 3, 9)), post(2, local(2027, 12, 2, 9))
    assert scheduler.keep_probability(recent, now, CFG) > scheduler.keep_probability(old, now, CFG) > 0.4
    assert scheduler.keep_probability({**old, "pinned": True}, now, CFG) == 1.0
    ancient = post(3, local(2000, 1, 1))
    assert rotation.draw_cycle({1: {**ancient, "pinned": True}}, None, now, CFG, random.Random(0)) == [1]


def test_cycle_is_fixed_and_new_posts_only_join_later_cycles():
    now = local(2026, 12, 3, 10)
    rng = random.Random(1)
    posts = [post(i, local(2026, 12, 1)) for i in range(1, 6)]
    elig = rotation.eligible(posts)
    state = rotation.State()
    rotation.sync(state, elig)
    rotation.ensure(state, elig, 1, now, CFG, rng)
    first = list(state.cycles[0])

    newcomer = post(9, local(2026, 12, 3, 9))
    elig = rotation.eligible(posts + [newcomer])
    rotation.sync(state, elig)
    assert state.cycles[0] == first  # the running cycle does not change
    assert all(9 in c for c in state.cycles[1:])

    served = [rotation.pop(state) for _ in range(len(first))]
    assert served == first and 9 not in served


def test_exclusion_deletion_and_pins_are_followed():
    now = local(2026, 12, 3, 10)
    rng = random.Random(2)
    posts = [post(i, local(2000, 1, 1)) for i in range(1, 5)]  # ancient: mostly dropped from new cycles
    state = rotation.State()
    elig = rotation.eligible(posts)
    rotation.sync(state, elig)
    rotation.ensure(state, elig, 8, now, CFG, rng)
    posts[0]["exclude_from_rotation"] = True
    del posts[1]
    posts[2]["pinned"] = True
    elig = rotation.eligible(posts)
    rotation.sync(state, elig)
    for c in state.cycles:
        assert 1 not in c and 2 not in c
    assert all(4 in c for c in state.cycles[1:])


def test_no_immediate_repeat_across_cycles():
    now = local(2026, 12, 3, 10)
    rng = random.Random(3)
    elig = rotation.eligible([post(i, local(2026, 12, 3), pinned=True) for i in range(1, 4)])
    state = rotation.State()
    rotation.ensure(state, elig, 60, now, CFG, rng)
    seq = [i for c in state.cycles for i in c]
    assert all(a != b for a, b in zip(seq, seq[1:]))


def upload(client, rgb):
    buf = io.BytesIO()
    Image.new("RGB", (100, 60), rgb).save(buf, format="PNG")
    r = client.post("/posts", files={"image": ("a.png", buf.getvalue(), "image/png")})
    return r.json()["id"]


def test_schedule_lists_queue_then_rotation_with_times_and_matches_the_frame(tmp_path):
    now = local(2026, 12, 3, 7)
    clock = {"now": now}
    client = TestClient(create_app(tmp_path, now_fn=lambda: clock["now"], rng=random.Random(5)))
    conn = db.connect(tmp_path / "atchou.sqlite")
    ids = [upload(client, (i * 40, 0, 0)) for i in range(4)]
    for i in ids[:3]:  # already shown on a previous day
        conn.execute("UPDATE posts SET shown_at = '2026-12-01T09:00:00Z', created_at = '2026-12-01T08:00:00Z' WHERE id = ?", (i,))
    conn.execute("UPDATE posts SET created_at = '2026-12-03T05:30:00Z' WHERE id = ?", (ids[3],))  # waits in the day queue
    conn.commit()

    body = client.get("/schedule?days=3").json()
    items = body["items"]
    assert items[0]["post_id"] == ids[3] and items[0]["kind"] == "queue"
    assert {i["kind"] for i in items[1:]} == {"rotation"}
    times = [i["at"] for i in items]
    assert times == sorted(times) and len(set(times)) == len(times)
    assert client.get("/schedule?days=3").json() == body  # stable between calls

    # The frame then shows exactly what was announced.
    token = frame.add_device(conn, "tv")
    shown = []
    for item in items[:6]:
        clock["now"] = datetime.strptime(item["at"], "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
        r = client.get("/frame/image?format=png", headers={"Authorization": f"Bearer {token}"})
        assert r.status_code == 200
        shown.append(int(r.headers["etag"].split("-")[0].strip('"')))
    assert shown == [i["post_id"] for i in items[:6]]


def test_a_dated_post_takes_one_slot_and_undated_posts_get_the_other():
    dated = post(1, local(2026, 12, 4), shown=None, show_on="2026-12-06")
    free = post(2, local(2026, 12, 4), shown=None)
    when = scheduler.planned([dated, free], CFG)
    assert when[1] == local(2026, 12, 6, 6)
    assert when[2] == local(2026, 12, 4, 6)
    two = [post(i, local(2026, 12, 4), shown=None, show_on="2026-12-06") for i in (1, 2)]
    assert scheduler.next_slot(local(2026, 12, 5, 20), CFG, scheduler.dated_counts(two)) == local(2026, 12, 7, 6)


def test_undated_posts_never_exceed_the_slots_of_a_day():
    backlog = [post(i, local(2026, 12, 4), shown=None) for i in (1, 2, 3, 4)]
    items = rotation.plan(db.connect(":memory:"), backlog, 9, local(2026, 12, 5, 20), CFG, random.Random(0), 3)
    per_day = {}
    for i in items:
        day = datetime.strptime(i["at"], "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc).astimezone(BRU).date()
        per_day[day] = per_day.get(day, 0) + 1
    assert max(per_day.values()) == 2 and [i["post_id"] for i in items[:4]] == [1, 2, 3, 4]


def test_a_dated_post_shown_early_is_shown_again_on_its_day():
    early = post(1, local(2026, 12, 4), shown="2026-12-05T14:00:30Z", show_on="2026-12-06")
    other = post(2, local(2026, 12, 1))
    assert scheduler.queued([early, other], local(2026, 12, 5, 20), CFG) == []
    assert [p["id"] for p in scheduler.queued([early, other], local(2026, 12, 6, 7), CFG)] == [1]
    assert scheduler.next_wake(local(2026, 12, 5, 20), [early, other], CFG) == local(2026, 12, 6, 6)
    items = rotation.plan(db.connect(":memory:"), [early, other], 2, local(2026, 12, 5, 20), CFG, random.Random(0), 2)
    assert (items[0]["post_id"], items[0]["kind"]) == (1, "queue")
