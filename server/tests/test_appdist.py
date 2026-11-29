import json

from fastapi.testclient import TestClient

from atchou_server.app import create_app


def test_no_release_yet(tmp_path):
    c = TestClient(create_app(tmp_path))
    assert c.get("/api/app/latest").status_code == 404
    assert c.get("/app/atchou.apk").status_code == 404
    assert "Aucune version" in c.get("/").text


def test_favicons_are_public(tmp_path):
    c = TestClient(create_app(tmp_path))
    for name, kind in [("favicon.svg", "image/svg+xml"), ("favicon.ico", "image/x-icon"), ("apple-touch-icon.png", "image/png")]:
        r = c.get(f"/{name}")
        assert r.status_code == 200 and r.headers["content-type"] == kind
    assert 'href="/favicon.svg"' in c.get("/").text


def test_release_is_public(tmp_path):
    (tmp_path / "app").mkdir()
    (tmp_path / "app" / "atchou.apk").write_bytes(b"apk")
    (tmp_path / "app" / "latest.json").write_text(
        json.dumps({"versionCode": 3, "versionName": "1.2", "sha256": "ab"})
    )
    c = TestClient(create_app(tmp_path))
    assert c.get("/api/app/latest").json() == {
        "versionCode": 3, "versionName": "1.2", "sha256": "ab", "url": "/app/atchou.apk",
    }
    assert c.get("/app/atchou.apk").content == b"apk"
    assert "Version 1.2" in c.get("/").text
