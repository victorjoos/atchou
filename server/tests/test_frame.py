import io
import random
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

from fastapi.testclient import TestClient
from PIL import Image

from atchou_server import db, frame, imaging, scheduler
from atchou_server.app import create_app
from atchou_server.config import Config

CFG = Config()
BRU = ZoneInfo("Europe/Brussels")


def local(y, mo, d, h=0, mi=0):
    return datetime(y, mo, d, h, mi, tzinfo=BRU).astimezone(timezone.utc)


def post(id, created, shown=None, show_on=None, pinned=False, excluded=False):
    return {"id": id, "created_at": created.strftime("%Y-%m-%dT%H:%M:%SZ"), "show_on": show_on,
            "shown_at": shown, "pinned": pinned, "exclude_from_rotation": excluded}


def test_queue_is_oldest_first_and_carries_over():
    now = local(2026, 12, 3, 10)
    posts = [
        post(1, local(2026, 12, 2, 9)),  # missed yesterday
        post(2, local(2026, 12, 3, 8)),
        post(3, local(2026, 12, 3, 9)),
        post(4, local(2026, 12, 1, 9), shown="2026-12-01T10:00:00Z"),
        post(5, local(2026, 12, 3, 9), show_on="2026-12-10"),
    ]
    # Undated posts follow the default slots (06:00, 15:00), one per slot, in posting order.
    assert [p["id"] for p in scheduler.queued(posts, now, CFG)] == [1]
    assert [p["id"] for p in scheduler.queued(posts, local(2026, 12, 3, 15), CFG)] == [1, 2]
    # Never more than one undated picture per slot: a missed slot is not made up for.
    assert [p["id"] for p in scheduler.queued(posts, local(2026, 12, 4, 6), CFG)] == [1]


def test_day_is_split_equally_and_exact_time_is_used():
    day = [post(i, local(2026, 12, 3, 9), show_on="2026-12-05") for i in (1, 2)]
    when = scheduler.planned(day + [post(3, local(2026, 12, 3, 9), show_on="2026-12-05T18:30")], CFG)
    assert when[3] == local(2026, 12, 5, 18, 30)
    assert when[1] == local(2026, 12, 5, 12, 15) and local(2026, 12, 5, 6) < when[2] < when[3]


def test_day_only_uses_default_slots_and_bumps_undated():
    dated = [post(1, local(2026, 12, 3, 9), show_on="2026-12-04"), post(2, local(2026, 12, 3, 9), show_on="2026-12-04")]
    free = post(3, local(2026, 12, 3, 16))
    when = scheduler.planned(dated + [free], CFG)
    assert when[1] == local(2026, 12, 4, 6) and when[2] == local(2026, 12, 4, 15)
    assert when[3] == local(2026, 12, 5, 6)  # 4 Dec belongs to the dated posts


def test_next_wake_quiet_busy_scheduled_and_clamped():
    shown = post(1, local(2026, 12, 1), shown="2026-12-01T10:00:00Z")
    assert scheduler.next_wake(local(2026, 12, 3, 7), [shown], CFG) == local(2026, 12, 3, 15)
    assert scheduler.next_wake(local(2026, 12, 3, 16), [shown], CFG) == local(2026, 12, 4, 6)
    busy = [shown, post(2, local(2026, 12, 3, 9))]
    assert scheduler.next_wake(local(2026, 12, 3, 10), busy, CFG) == local(2026, 12, 3, 15)
    assert scheduler.next_wake(local(2026, 12, 3, 21, 30), busy, CFG) == local(2026, 12, 4, 6)
    future = [shown, post(3, local(2026, 12, 3, 9), show_on="2026-12-04")]
    assert scheduler.next_wake(local(2026, 12, 3, 7), future, CFG) == local(2026, 12, 3, 15)
    assert scheduler.next_wake(local(2026, 12, 3, 16), future, CFG) == local(2026, 12, 4, 6)
    assert scheduler.next_wake(local(2026, 12, 3, 5, 55), [shown], CFG) == local(2026, 12, 3, 6, 10)  # min 15 min


def make_client(tmp_path):
    clock = {"now": local(2026, 12, 3, 10)}
    app = create_app(tmp_path, now_fn=lambda: clock["now"], rng=random.Random(1))
    client = TestClient(app)
    token = frame.add_device(db.connect(tmp_path / "atchou.sqlite"), "salon")
    client.headers["Authorization"] = f"Bearer {token}"
    client.stamp = (tmp_path / "atchou.sqlite", lambda: clock["now"])
    return client, clock


def upload(client, color, **data):
    buf = io.BytesIO()
    Image.new("RGB", (100, 60), color).save(buf, format="PNG")
    r = client.post("/posts", files={"image": ("a.png", buf.getvalue(), "image/png")}, data=data)
    assert r.status_code == 201
    # created_at defaults to the real time; pin it relative to the fake clock so tests do not depend on today's date
    path, now = client.stamp
    conn = db.connect(path)
    conn.execute("UPDATE posts SET created_at = ? WHERE id = ?", ((now() - timedelta(days=1)).strftime("%Y-%m-%dT%H:%M:%SZ"), r.json()["id"]))
    conn.commit()
    return r.json()["id"]


def test_frame_requires_token(tmp_path):
    client, _ = make_client(tmp_path)
    assert client.get("/frame/image", headers={"Authorization": "Bearer nope"}).status_code == 401
    assert client.get("/frame/image", headers={"Authorization": ""}).status_code == 401


def test_frame_flow(tmp_path):
    client, clock = make_client(tmp_path)
    r = client.get("/frame/image")
    assert r.status_code == 204 and "x-next-wake-at" in r.headers  # nothing posted yet

    upload(client, (255, 0, 0))
    r = client.get("/frame/image", params={"battery": 87, "battery_mv": 3900})
    assert r.status_code == 200 and len(r.content) == 192000
    assert r.headers["x-next-wake-at"] == "2026-12-03T14:00:00Z"  # quiet day: 15:00 Brussels slot
    etag = r.headers["etag"]
    assert client.get("/frame/image", headers={"If-None-Match": etag}).status_code == 304

    # A second poll within the minimum interval does not advance.
    b = upload(client, (0, 0, 255))
    clock["now"] += timedelta(minutes=5)
    assert client.get("/frame/image", headers={"If-None-Match": etag}).status_code == 304

    # The morning slot is used by the first picture: the queued post waits for the 15:00 slot.
    clock["now"] += timedelta(hours=1)
    assert client.get("/frame/image", headers={"If-None-Match": etag}).status_code == 304
    clock["now"] = local(2026, 12, 3, 15)
    r = client.get("/frame/image", params={"format": "png"})
    assert r.status_code == 200 and r.headers["content-type"] == "image/png"
    assert Image.open(io.BytesIO(r.content)).convert("RGB").getpixel((0, 0)) == (0, 0, 255)

    # Night: the picture does not change; deleting the current one forces a new pick.
    clock["now"] = local(2026, 12, 3, 23)
    client.delete(f"/posts/{b}")
    r = client.get("/frame/image", params={"format": "png"})
    assert Image.open(io.BytesIO(r.content)).convert("RGB").getpixel((0, 0)) == (255, 0, 0)


def test_frame_status_reports_overdue(tmp_path):
    client, clock = make_client(tmp_path)
    assert client.get("/frame-status").json()[0]["last_seen"] is None
    client.get("/frame/image", params={"battery": 64})
    s = client.get("/frame-status").json()[0]
    assert s["battery_pct"] == 64 and s["online"] and s["last_seen"] == "2026-12-03T09:00:00Z"

    clock["now"] += timedelta(days=2)
    assert client.get("/frame-status").json()[0]["online"] is False

    # A frame last seen before wake times were recorded falls back to the longest sleep.
    conn = db.connect(tmp_path / "atchou.sqlite")
    conn.execute("UPDATE devices SET expected_wake = NULL, last_seen = ?", ((clock["now"] - timedelta(hours=26)).strftime("%Y-%m-%dT%H:%M:%SZ"),))
    conn.commit()
    assert client.get("/frame-status").json()[0]["online"] is False


def test_schedule_starts_at_the_wake_time_given_to_the_frame(tmp_path):
    client, clock = make_client(tmp_path)
    upload(client, (255, 0, 0))
    r = client.get("/frame/image")
    wake = r.headers["x-next-wake-at"]
    new = upload(client, (0, 0, 255))  # queued: the frame will show it at that wake, not before
    first = client.get("/schedule").json()["items"][0]
    assert first["post_id"] == new and first["at"] == wake


def test_low_battery_badge_and_charge_screen(tmp_path):
    client, clock = make_client(tmp_path)
    upload(client, (255, 255, 255))
    normal = client.get("/frame/image", params={"format": "png", "battery": 80})
    low = client.get("/frame/image", params={"format": "png", "battery": 10})
    assert low.status_code == 200 and low.headers["etag"].endswith('-low"')
    a = Image.open(io.BytesIO(normal.content)).convert("RGB")
    b = Image.open(io.BytesIO(low.content)).convert("RGB")
    assert a != b and a.getpixel((0, 0)) == b.getpixel((0, 0))  # only the badge differs

    r = client.get("/frame/image", params={"battery": 3})
    assert r.status_code == 200 and len(r.content) == 192000 and r.headers["etag"] == '"low-battery"'
    assert client.get("/frame/image", params={"battery": 3}, headers={"If-None-Match": '"low-battery"'}).status_code == 304


def test_frame_rotation_turns_the_image_and_changes_the_etag(tmp_path):
    from dataclasses import replace
    upright, _ = make_client(tmp_path / "a")
    turned_app = create_app(tmp_path / "b", config=replace(Config(), frame_rotation=180),
                            now_fn=lambda: local(2026, 12, 3, 10), rng=random.Random(1))
    turned = TestClient(turned_app)
    turned.stamp = (tmp_path / "b" / "atchou.sqlite", lambda: local(2026, 12, 3, 10))
    turned.headers["Authorization"] = "Bearer " + frame.add_device(db.connect(tmp_path / "b" / "atchou.sqlite"), "salon")
    for c in (upright, turned):
        upload(c, (255, 0, 0))
    a = upright.get("/frame/image", params={"format": "png"})
    b = turned.get("/frame/image", params={"format": "png"})
    assert b.headers["etag"].endswith('-r180"') and a.headers["etag"] != b.headers["etag"]
    assert Image.open(io.BytesIO(b.content)).convert("RGB") == Image.open(io.BytesIO(a.content)).convert("RGB").rotate(180)
    ab = upright.get("/frame/image").content
    bb = turned.get("/frame/image").content
    assert bb == imaging.flip_panel_buffer(ab) and imaging.flip_panel_buffer(bb) == ab
    # A frame that turns its own pictures (newer firmware) gets them upright.
    own = turned.get("/frame/image", headers={"X-Handles-Rotation": "1"})
    assert own.content == ab and own.headers["etag"] == upright.get("/frame/image").headers["etag"]


def test_quantize_with_a_measured_palette_only_uses_the_six_colors():
    import numpy as np
    measured = [(30, 30, 40), (200, 200, 190), (210, 190, 20), (170, 40, 30), (20, 50, 120), (40, 110, 60)]
    arr = np.full((480, 800, 3), 10, dtype=np.uint8)
    arr[240:] = np.random.default_rng(0).integers(0, 256, (240, 800, 3), dtype=np.uint8)
    out = imaging.quantize(Image.fromarray(arr), imaging.EditParams(mode="dither"), measured)
    assert np.asarray(out).max() < 6
    imaging.to_panel_buffer(out)
