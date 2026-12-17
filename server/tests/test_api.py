import io
import json

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from atchou_server import imaging
from atchou_server.app import create_app


@pytest.fixture
def client(tmp_path):
    return TestClient(create_app(tmp_path))


def photo(w=1200, h=900) -> bytes:
    img = Image.new("RGB", (w, h))
    for x in range(w):
        for y in range(0, h, 10):
            img.putpixel((x, y), (x * 255 // w, y * 255 // h, 128))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    return buf.getvalue()


def test_render_uses_only_palette_colors():
    out = imaging.render(imaging.load_image(photo()), imaging.EditParams(author="Emma", show_author=True, mode="drawing"))
    assert out.size == (800, 480)
    allowed = {rgb for _, rgb, _ in imaging.PALETTE}
    assert {c for _, c in out.convert("RGB").getcolors()} <= allowed
    assert len(imaging.to_panel_buffer(out)) == 800 * 480 // 2


def test_drawing_mode_whitens_gray_paper():
    paper = Image.new("RGB", (1000, 600), (190, 185, 175))
    paper.paste((20, 20, 20), (100, 100, 500, 140))
    out = imaging.render(paper, imaging.EditParams(mode="drawing")).convert("RGB")
    assert out.getpixel((790, 470)) == (255, 255, 255)
    assert out.getpixel((300, 95)) == (0, 0, 0)


def test_post_lifecycle(client):
    r = client.post("/posts", files={"image": ("a.jpg", photo(), "image/jpeg")},
                    data={"author": "Emma", "show_author": "true", "show_on": "2026-12-01", "mode": "drawing"})
    assert r.status_code == 201
    post = r.json()
    assert post["author"] == "Emma" and post["show_author"] is True

    img = client.get(post["image_url"])
    assert Image.open(io.BytesIO(img.content)).size == (800, 480)

    assert client.patch(f"/posts/{post['id']}", json={"pinned": True}).json()["pinned"] is True
    assert [p["id"] for p in client.get("/posts").json()] == [post["id"]]
    assert "Emma" in client.get("/authors").json()

    assert client.delete(f"/posts/{post['id']}").status_code == 204
    assert client.get(f"/posts/{post['id']}").status_code == 404


def test_preview_and_validation(client):
    f = {"image": ("a.jpg", photo(), "image/jpeg")}
    assert client.post("/preview", files=f, data={"crop": "0,0,0.5,0.5", "rotate": "90"}).status_code == 200
    assert client.post("/preview", files=f, data={"rotate": "45"}).status_code == 422
    assert client.post("/preview", files={"image": ("a.txt", b"nope", "text/plain")}).status_code == 400
    assert client.post("/posts", files=f, data={"show_on": "bad"}).status_code == 422


def test_tone_map_s_curve_and_saturation():
    img = Image.new("RGB", (4, 1))
    img.putdata([(0, 0, 0), (64, 64, 64), (128, 128, 128), (192, 192, 192)])
    assert imaging.tone_map(img, imaging.Tone()) is img
    out = list(imaging.tone_map(img, imaging.Tone(strength=0.6)).get_flattened_data())
    assert out[0] == (0, 0, 0) and out[1][0] < 64 and abs(out[2][0] - 128) <= 1 and out[3][0] > 192
    # Highlight compress softens the curve's lift at the top; a shadow boost lifts darks.
    soft = imaging.tone_map(img, imaging.Tone(strength=0.6, highlight_compress=2)).get_flattened_data()[3]
    assert soft[0] < out[3][0]
    lifted = imaging.tone_map(img, imaging.Tone(shadow_boost=1)).get_flattened_data()[1]
    assert lifted[0] > 64
    red = Image.new("RGB", (1, 1), (200, 100, 100))
    assert imaging.tone_map(red, imaging.Tone(saturation=1.5)).getpixel((0, 0))[0] > 200


def test_calibrated_palette_is_applied_and_cached(tmp_path):
    import json
    from atchou_server import calibration, panels
    colors = [(2, 2, 2), (179, 182, 171), (201, 184, 0), (117, 10, 0), (0, 47, 107), (33, 69, 40)]
    calibration.save_palette(tmp_path, colors)
    measured, version = imaging.load_calibration(tmp_path)
    assert measured == colors and version.startswith("cal")

    # A mid gray under the real white/black must dither differently from the theoretical palette.
    gray = Image.new("RGB", (imaging.WIDTH, imaging.HEIGHT), (200, 200, 200))
    params = imaging.EditParams()
    plain = imaging.to_panel_buffer(imaging.quantize(gray, params))
    cal = imaging.to_panel_buffer(imaging.quantize(gray, params, measured))
    assert len(cal) == 192000 and plain != cal


def test_calibration_measure_reads_chart_photo():
    from atchou_server import calibration
    chart = calibration.pattern_image().convert("RGB")
    buf = io.BytesIO()
    chart.save(buf, format="PNG")
    assert calibration.measure(buf.getvalue()) == [tuple(c) for c in imaging.THEORETICAL]
    flipped = io.BytesIO()
    chart.rotate(180).save(flipped, format="PNG")
    try:
        calibration.measure(flipped.getvalue())
        assert False, "an upside-down chart must be rejected"
    except ValueError:
        pass


def test_overlay_is_stored_apart_rendered_in_palette_and_editable(client):
    stroke = {"type": "stroke", "color": "red", "width": 20, "points": [[100, 100], [700, 100]]}
    r = client.post("/posts", files={"image": ("a.jpg", photo(), "image/jpeg")}, data={"overlay": json.dumps([stroke])})
    post = r.json()
    assert post["overlay"] == [stroke] and "overlay" not in post["params"]
    shown = Image.open(io.BytesIO(client.get(post["image_url"]).content)).convert("RGB")
    assert shown.getpixel((400, 100)) == (255, 0, 0)

    sticker = {"type": "sticker", "color": "blue", "shape": "heart", "x": 400, "y": 300, "size": 120}
    text = {"type": "text", "color": "green", "text": "Coucou", "x": 50, "y": 400, "size": 40}
    client.patch(f"/posts/{post['id']}", json={"overlay": [sticker, text]})
    assert client.get(f"/posts/{post['id']}").json()["overlay"] == [sticker, text]
    shown = Image.open(io.BytesIO(client.get(post["image_url"]).content)).convert("RGB")
    assert shown.getpixel((400, 100)) != (255, 0, 0) and shown.getpixel((400, 300)) == (0, 0, 255)

    # The panel only contains palette colors, and the frame can tell the drawing changed.
    assert client.patch(f"/posts/{post['id']}", json={"overlay": [{"type": "stroke", "color": "pink", "width": 3, "points": [[1, 1]]}]}).status_code == 422
    assert client.post("/preview", files={"image": ("a.jpg", photo(), "image/jpeg")}, data={"overlay": "nope"}).status_code == 422


def test_base_image_has_no_drawing_and_author_label_is_editable(client):
    stroke = {"type": "stroke", "color": "red", "width": 20, "points": [[100, 100], [700, 100]]}
    post = client.post("/posts", files={"image": ("a.jpg", photo(), "image/jpeg")},
                       data={"overlay": json.dumps([stroke]), "author": "Emma", "mode": "drawing"}).json()
    pixel = lambda url: Image.open(io.BytesIO(client.get(url).content)).convert("RGB")
    assert pixel(post["image_url"]).getpixel((400, 100)) == (255, 0, 0)
    assert pixel(post["image_url"] + "?overlay=false").getpixel((400, 100)) != (255, 0, 0)

    before = pixel(post["image_url"] + "?overlay=false")
    client.patch(f"/posts/{post['id']}", json={"author": "Léo", "show_author": True})
    assert pixel(post["image_url"] + "?overlay=false") != before  # the label follows the edited name


def test_photos_have_no_author_label(client):
    post = client.post("/posts", files={"image": ("a.jpg", photo(), "image/jpeg")},
                       data={"author": "Emma", "show_author": "true"}).json()
    assert post["author"] == "" and "Emma" not in client.get("/authors").json()
    params = imaging.EditParams(author="Emma", show_author=True)
    assert not imaging.label_shown(params)


def test_shared_connection_survives_parallel_requests(tmp_path):
    from concurrent.futures import ThreadPoolExecutor

    from atchou_server import db

    conn = db.connect(tmp_path / "t.sqlite")
    for i in range(5):
        conn.execute("INSERT INTO authors (name) VALUES (?)", (f"a{i}",))
    conn.commit()

    def work(i):
        if i % 3 == 0:
            conn.execute("UPDATE authors SET last_used = last_used")
            conn.commit()
            return 5
        return len(conn.execute("SELECT * FROM authors").fetchall())

    with ThreadPoolExecutor(16) as ex:
        assert set(ex.map(work, range(900))) == {5}


def test_delete_is_per_frame(client, tmp_path):
    import sqlite3
    raw = sqlite3.connect(tmp_path / "atchou.sqlite")
    for i in (1, 2, 3):
        raw.execute("INSERT INTO devices (name, token_hash) VALUES (?, ?)", (f"f{i}", f"h{i}"))
    raw.commit()
    raw.close()
    post = client.post("/posts", files={"image": ("a.jpg", photo(), "image/jpeg")}).json()  # every frame
    assert post["frames"] is None
    assert client.delete(f"/posts/{post['id']}?frame=2").status_code == 204
    assert client.get(f"/posts/{post['id']}").json()["frames"] == [1, 3]
    assert client.get("/posts?frame=2").json() == []
    assert [p["id"] for p in client.get("/posts?frame=1").json()] == [post["id"]]
    assert client.delete(f"/posts/{post['id']}?frame=9").status_code == 404
    assert client.delete(f"/posts/{post['id']}?frame=1").status_code == 204
    assert client.get(f"/posts/{post['id']}/image").status_code == 200
    assert client.delete(f"/posts/{post['id']}?frame=3").status_code == 204
    assert client.get(f"/posts/{post['id']}").status_code == 404
    assert not (tmp_path / "posts" / str(post["id"])).exists()
