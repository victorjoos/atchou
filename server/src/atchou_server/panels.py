"""Panel images built on demand from the stored original, so a new calibration applies everywhere."""

import hashlib
import json
import os

from pathlib import Path

from . import db
from . import imaging


def _write_atomic(path: Path, data: bytes) -> None:
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_bytes(data)
    os.replace(tmp, path)


def _params(conn: db.Database, post_id: int) -> imaging.EditParams:
    row = conn.execute("SELECT params, overlay, author, show_author FROM posts WHERE id = ?", (post_id,)).fetchone()
    params = json.loads(row["params"])
    params.update(author=row["author"], show_author=bool(row["show_author"]))  # editable after posting
    return imaging.EditParams(**params, overlay=json.loads(row["overlay"]))


def invalidate(data_dir: Path, post_id: int) -> None:
    for f in (data_dir / "posts" / str(post_id)).glob("*"):
        if f.name in ("shown.png", "base.png") or f.name.startswith("panel-"):
            f.unlink(missing_ok=True)


def adjusted_image(data_dir: Path, conn: db.Database, post_id: int):
    d = data_dir / "posts" / str(post_id)
    return imaging.adjust(imaging.load_image((d / "original").read_bytes()), _params(conn, post_id))


def shown_png(data_dir: Path, conn: db.Database, post_id: int, overlay: bool = True) -> Path:
    """The cropped, adjusted picture as the app shows it (not quantized); without the drawing to re-edit it."""
    path = data_dir / "posts" / str(post_id) / ("shown.png" if overlay else "base.png")
    if not path.exists():
        params = _params(conn, post_id)
        if not overlay:
            params.overlay = []
        img = imaging.show(adjusted_image(data_dir, conn, post_id), params)
        _write_atomic(path, imaging.to_png(img))
    return path


def panel_file(data_dir: Path, conn: db.Database, post_id: int, fmt: str, tone: imaging.Tone = imaging.Tone()) -> tuple[Path, str]:
    """Return the quantized panel file ("bin" or "png") for the current calibration, plus its version."""
    measured, version = imaging.load_calibration(data_dir)
    edit = _params(conn, post_id)
    drawn = json.dumps([edit.overlay, edit.author if imaging.label_shown(edit) else ""])
    if drawn != '[[], ""]':  # a changed drawing or label changes the frame's ETag so it refetches the picture
        version += "o" + hashlib.sha1(drawn.encode()).hexdigest()[:6]
    if tone.active:
        version += "t" + tone.key()  # new tone settings change the ETag so the frame refetches
    d = data_dir / "posts" / str(post_id)
    path = d / f"panel-{version}.{fmt}"
    if not path.exists():
        params = _params(conn, post_id)
        out = imaging.quantize(adjusted_image(data_dir, conn, post_id), params, measured, tone)
        for stale in d.glob("panel-*"):
            stale.unlink(missing_ok=True)
        _write_atomic(d / f"panel-{version}.bin", imaging.to_panel_buffer(out))
        _write_atomic(d / f"panel-{version}.png", imaging.to_png(out))
    return path, version
