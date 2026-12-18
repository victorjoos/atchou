import json
import os
from dataclasses import asdict
import random
from datetime import date, datetime, timezone
from pathlib import Path

from fastapi import Depends, FastAPI, File, Form, HTTPException, UploadFile
from fastapi.responses import FileResponse, Response
from fastapi.staticfiles import StaticFiles
from PIL import UnidentifiedImageError
from pydantic import BaseModel

from . import access, admin, scheduler, schedule as schedule_api, appdist, auth, db, frame, imaging, panels, privacy, push
from .config import Config

class PostUpdate(BaseModel):
    author: str | None = None
    show_on: str | None = None
    pinned: bool | None = None
    exclude_from_rotation: bool | None = None
    overlay: list | None = None
    show_author: bool | None = None
    frames: list[int] | None = None


def _parse_crop(crop: str | None):
    if not crop:
        return None
    try:
        x, y, w, h = (float(v) for v in crop.split(","))
    except ValueError:
        raise HTTPException(422, "le recadrage doit être « x,y,l,h » (valeurs normalisées 0..1)")
    if not (0 <= x < 1 and 0 <= y < 1 and 0 < w <= 1 and 0 < h <= 1 and x + w <= 1.0001 and y + h <= 1.0001):
        raise HTTPException(422, "recadrage hors limites")
    return (x, y, w, h)


def _build_params(crop, rotate, brightness, contrast, author, show_author, mode) -> imaging.EditParams:
    if rotate % 90:
        raise HTTPException(422, "la rotation doit être un multiple de 90")
    if mode not in ("dither", "exact", "drawing"):
        raise HTTPException(422, "le mode doit être « dither », « exact » ou « drawing »")
    return imaging.EditParams(
        crop=_parse_crop(crop), rotate=rotate, brightness=brightness, contrast=contrast,
        author=author, show_author=show_author, mode=mode,
    )


def _overlay(raw) -> list[dict]:
    try:
        return imaging.parse_overlay(raw)
    except ValueError as e:
        raise HTTPException(422, str(e))


def _load(upload_bytes: bytes):
    try:
        return imaging.load_image(upload_bytes)
    except (UnidentifiedImageError, OSError):
        raise HTTPException(400, "image invalide")


def create_app(data_dir: Path | None = None, config: Config | None = None, now_fn=None, rng=None, google_verifier=None, push_sender=None) -> FastAPI:
    data_dir = Path(data_dir or os.environ.get("ATCHOU_DATA_DIR", "data"))
    (data_dir / "posts").mkdir(parents=True, exist_ok=True)
    conn = db.connect(data_dir / "atchou.sqlite")
    cfg = config or Config.load(Path(os.environ.get("ATCHOU_CONFIG", data_dir / "config.toml")))
    admin.load_overrides(cfg, data_dir / "settings.json")
    app = FastAPI(title="Atchou")
    auth_router, require_user = auth.make_auth(cfg, data_dir, google_verifier or auth.verify_google_token)
    app.include_router(auth_router)
    app.include_router(appdist.make_router(data_dir))
    app.include_router(privacy.make_router())
    now_fn = now_fn or (lambda: datetime.now(timezone.utc))
    rng = rng or random.Random()
    app.include_router(frame.make_router(conn, data_dir, cfg, now_fn, rng))
    app.include_router(schedule_api.make_router(conn, cfg, now_fn, rng, require_user))
    sender = push_sender or push.make_sender(cfg)
    app.include_router(push.make_router(conn, require_user))
    app.include_router(admin.make_router(conn, cfg, data_dir, require_user, now_fn, now_fn(), sender))
    app.mount("/web", StaticFiles(directory=Path(__file__).parent / "static" / "web", html=True), name="web")

    def post_dir(post_id: int) -> Path:
        return data_dir / "posts" / str(post_id)

    def row_to_dict(row) -> dict:
        d = dict(row)
        for k in ("pinned", "exclude_from_rotation", "show_author"):
            d[k] = bool(d[k])
        d["params"] = json.loads(d["params"])
        d["overlay"] = json.loads(d["overlay"])
        d["frames"] = access.parse_frames(d["frames"])
        d["image_url"] = f"/posts/{d['id']}/image"
        return d

    def get_row(post_id: int, user=None):
        row = conn.execute("SELECT * FROM posts WHERE id = ?", (post_id,)).fetchone()
        if row is None or not access.post_visible(row, access.user_frame_ids(conn, cfg, user)):
            raise HTTPException(404, "publication introuvable")
        return row

    @app.get("/frames")
    def frames(user=Depends(require_user)):
        """The frames the signed-in user may send to."""
        allowed = access.user_frame_ids(conn, cfg, user)
        return [{"id": r["id"], "name": r["name"]} for r in conn.execute("SELECT id, name FROM devices ORDER BY id") if r["id"] in allowed]

    def _targets(user, chosen) -> str | None:
        """[chosen]: JSON list of frame ids or a list; empty means all the user's frames."""
        if isinstance(chosen, str):
            try:
                chosen = json.loads(chosen) if chosen.strip() else []
                if not isinstance(chosen, list):
                    raise ValueError
            except ValueError:
                raise HTTPException(422, "frames doit être une liste d’identifiants de cadres")
        try:
            return access.targets(conn, access.user_frame_ids(conn, cfg, user), chosen)
        except (ValueError, TypeError) as e:
            raise HTTPException(422, str(e))

    @app.post("/preview", dependencies=[Depends(require_user)])
    async def preview(
        image: UploadFile = File(...),
        crop: str | None = Form(None),
        rotate: int = Form(0),
        brightness: float = Form(1.0),
        contrast: float = Form(1.0),
        author: str | None = Form(None),
        show_author: bool = Form(False),
        mode: str = Form("dither"),
        overlay: str = Form("[]"),
    ):
        params = _build_params(crop, rotate, brightness, contrast, author, show_author, mode)
        params.overlay = _overlay(overlay)
        shown = imaging.show(imaging.adjust(_load(await image.read()), params), params)
        return Response(imaging.to_png(shown), media_type="image/png")

    @app.post("/posts", status_code=201, dependencies=[Depends(require_user)])
    async def create_post(
        image: UploadFile = File(...),
        author: str = Form(""),
        sender: str = Form(""),
        show_on: str | None = Form(None),
        pinned: bool = Form(False),
        exclude_from_rotation: bool = Form(False),
        crop: str | None = Form(None),
        rotate: int = Form(0),
        brightness: float = Form(1.0),
        contrast: float = Form(1.0),
        show_author: bool = Form(False),
        mode: str = Form("dither"),
        overlay: str = Form("[]"),
        frames: str | None = Form(None),
        user=Depends(require_user),
    ):
        # The sender is the signed-in account's first name; `author` is the child who made it ("drawn by").
        if user:
            sender = user["name"]
        sender = sender.split()[0] if sender.split() else ""
        strokes = _overlay(overlay)
        target = _targets(user, frames)
        if show_on:
            if not scheduler.valid_show_on(show_on):
                raise HTTPException(422, "show_on doit être au format AAAA-MM-JJ ou AAAA-MM-JJTHH:MM")
        params = _build_params(crop, rotate, brightness, contrast, author, show_author, mode)
        original = await image.read()
        imaging.adjust(_load(original), params)  # reject unusable images before saving anything

        cur = conn.execute(
            "INSERT INTO posts (author, sender, show_on, pinned, exclude_from_rotation, show_author, params, overlay, frames)"
            " VALUES (?,?,?,?,?,?,?,?,?)",
            (author.strip() if mode == "drawing" else "", sender, show_on or None, pinned, exclude_from_rotation, show_author,
             json.dumps({k: v for k, v in asdict(params).items() if k != "overlay"}), json.dumps(strokes), target),
        )
        post_id = cur.lastrowid
        if author.strip() and mode == "drawing":
            conn.execute(
                "INSERT INTO authors (name) VALUES (?) ON CONFLICT(name) DO UPDATE SET last_used = strftime('%Y-%m-%dT%H:%M:%SZ','now')",
                (author.strip(),),
            )
        conn.commit()

        d = post_dir(post_id)
        d.mkdir(parents=True)
        (d / "original").write_bytes(original)
        return row_to_dict(get_row(post_id))

    @app.get("/posts")
    def list_posts(frame: int | None = None, user=Depends(require_user)):
        allowed = access.user_frame_ids(conn, cfg, user)
        if frame is not None:
            # One frame's posts, with `shown_at` as that frame saw them.
            if frame not in allowed:
                raise HTTPException(404, "cadre introuvable")
            return [row_to_dict(p) for p in sorted(access.posts_for_device(conn, frame), key=lambda p: -p["id"])]
        rows = conn.execute("SELECT * FROM posts ORDER BY id DESC").fetchall()
        return [row_to_dict(r) for r in rows if access.post_visible(r, allowed)]

    @app.get("/posts/{post_id}")
    def get_post(post_id: int, user=Depends(require_user)):
        return row_to_dict(get_row(post_id, user))

    @app.get("/posts/{post_id}/image")
    def get_image(post_id: int, overlay: bool = True, user=Depends(require_user)):
        get_row(post_id, user)
        return FileResponse(panels.shown_png(data_dir, conn, post_id, overlay), media_type="image/png")

    @app.patch("/posts/{post_id}")
    def update_post(post_id: int, body: PostUpdate, user=Depends(require_user)):
        get_row(post_id, user)
        fields = body.model_dump(exclude_unset=True)
        if "frames" in fields:
            fields["frames"] = _targets(user, fields["frames"])
        if "overlay" in fields:
            fields["overlay"] = json.dumps(_overlay(fields["overlay"]))
        if "show_on" in fields and fields["show_on"]:
            if not scheduler.valid_show_on(fields["show_on"]):
                raise HTTPException(422, "show_on doit être au format AAAA-MM-JJ ou AAAA-MM-JJTHH:MM")
        if fields:
            sets = ", ".join(f"{k} = ?" for k in fields)
            conn.execute(f"UPDATE posts SET {sets} WHERE id = ?", (*fields.values(), post_id))
            conn.commit()
            if fields.keys() & {"overlay", "author", "show_author"}:
                panels.invalidate(data_dir, post_id)
        return row_to_dict(get_row(post_id, user))

    @app.delete("/posts/{post_id}", status_code=204)
    def delete_post(post_id: int, frame: int | None = None, user=Depends(require_user)):
        """Removes the post from [frame] only (default: every frame the user sees); the post itself goes once no frame has it."""
        row = get_row(post_id, user)
        allowed = access.user_frame_ids(conn, cfg, user)
        if frame is not None and frame not in allowed:
            raise HTTPException(404, "cadre introuvable")
        remaining = access.without_frames(conn, row["frames"], [frame] if frame is not None else allowed)
        if remaining:
            conn.execute("UPDATE posts SET frames = ? WHERE id = ?", (json.dumps(remaining), post_id))
            for f in ([frame] if frame is not None else allowed):
                conn.execute("DELETE FROM post_shown WHERE post_id = ? AND device_id = ?", (post_id, f))
            conn.commit()
            return
        conn.execute("DELETE FROM posts WHERE id = ?", (post_id,))
        conn.execute("DELETE FROM post_shown WHERE post_id = ?", (post_id,))
        conn.commit()
        d = post_dir(post_id)
        for f in d.glob("*"):
            f.unlink()
        d.rmdir()

    @app.get("/authors", dependencies=[Depends(require_user)])
    def authors():
        used = [r["name"] for r in conn.execute("SELECT name FROM authors ORDER BY last_used DESC")]
        kids = list(cfg.children)
        return kids + [a for a in used if a not in kids]

    return app

