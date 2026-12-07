"""Image pipeline: crop/rotate/adjust -> 800x480 six-color image."""

import hashlib
import io
import json
import math
from dataclasses import dataclass, field
from pathlib import Path
from typing import Literal

import numpy as np
from PIL import Image, ImageDraw, ImageEnhance, ImageFont, ImageOps

WIDTH, HEIGHT = 800, 480

# (name, RGB, native panel color code). Native codes follow the Waveshare
# 7.3" six-color (Spectra 6) driver; verify against the real panel.
PALETTE = [
    ("black", (0, 0, 0), 0x0),
    ("white", (255, 255, 255), 0x1),
    ("yellow", (255, 255, 0), 0x2),
    ("red", (255, 0, 0), 0x3),
    ("blue", (0, 0, 255), 0x5),
    ("green", (0, 255, 0), 0x6),
]

THEORETICAL = [rgb for _, rgb, _ in PALETTE]
PALETTE_FILE = "palette.json"

# "drawing" = exact palette (no dithering) after levelling the paper to white.
Mode = Literal["dither", "exact", "drawing"]


@dataclass
class EditParams:
    # Normalized crop box on the (EXIF-corrected, rotated) image; None = centered cover crop.
    crop: tuple[float, float, float, float] | None = None  # x, y, w, h in 0..1
    rotate: int = 0  # degrees clockwise, multiple of 90
    brightness: float = 1.0
    contrast: float = 1.0
    author: str | None = None
    show_author: bool = False
    mode: Mode = "dither"
    # Drawn on the 800x480 panel image, kept apart from the photo settings so it can be re-edited.
    overlay: list = field(default_factory=list)


def load_calibration(data_dir: Path) -> tuple[list[tuple[int, int, int]] | None, str]:
    """Measured panel colors (PALETTE order) and a version that changes whenever they do."""
    path = Path(data_dir) / PALETTE_FILE
    if not path.exists():
        return None, "std"
    raw = path.read_bytes()
    data = json.loads(raw)
    colors = [tuple(int(v) for v in data[name]) for name, _, _ in PALETTE]
    return colors, "cal" + hashlib.sha1(raw).hexdigest()[:8]


def _palette_image(colors=None) -> Image.Image:
    flat: list[int] = []
    for rgb in colors or THEORETICAL:
        flat.extend(rgb)
    # No padding: extra black entries would win over a measured (lighter) black and
    # give indices beyond the six real colours.
    img = Image.new("P", (1, 1))
    img.putpalette(flat)
    return img


def _crop_to_panel(img: Image.Image, crop) -> Image.Image:
    w, h = img.size
    if crop is None:
        target = WIDTH / HEIGHT
        if w / h > target:
            cw, ch = round(h * target), h
        else:
            cw, ch = w, round(w / target)
        box = ((w - cw) // 2, (h - ch) // 2, (w - cw) // 2 + cw, (h - ch) // 2 + ch)
    else:
        x, y, cw, ch = crop
        box = (round(x * w), round(y * h), round((x + cw) * w), round((y + ch) * h))
    return img.crop(box).resize((WIDTH, HEIGHT), Image.LANCZOS)


def label_shown(params: "EditParams") -> bool:
    """The "drawn by" label only exists on drawings, never on photos."""
    return params.mode == "drawing" and bool(params.show_author and params.author and params.author.strip())


def _draw_author(img: Image.Image, author: str) -> None:
    draw = ImageDraw.Draw(img)
    font = ImageFont.load_default(size=28)
    text = author.strip()
    left, top, right, bottom = draw.textbbox((0, 0), text, font=font)
    pad, margin = 10, 12
    tw, th = right - left, bottom - top
    x1, y1 = margin, HEIGHT - margin - th - 2 * pad
    box = (x1, y1, x1 + tw + 2 * pad + th // 2, y1 + th + 2 * pad)
    draw.rounded_rectangle(box, radius=(box[3] - box[1]) // 2, fill=(0, 0, 0), outline=(255, 255, 255), width=2)
    draw.text((x1 + pad + th // 4 - left, y1 + pad - top), text, font=font, fill=(255, 255, 255))


COLORS = {name: rgb for name, rgb, _ in PALETTE}
STICKERS = ("heart", "star", "circle", "square", "triangle")
MAX_ITEMS, MAX_POINTS = 200, 20000


def parse_overlay(raw: str | list | None) -> list[dict]:
    """Validate an overlay: strokes, texts and stickers in panel pixels (800x480) with palette color names."""
    if raw in (None, "", []):
        return []
    try:
        items = json.loads(raw) if isinstance(raw, str) else raw
        if not isinstance(items, list) or len(items) > MAX_ITEMS:
            raise ValueError("trop d'éléments")
        out, points = [], 0
        for it in items:
            kind, color = it["type"], it["color"]
            if color not in COLORS:
                raise ValueError("couleur inconnue")
            if kind == "stroke":
                pts = [(float(x), float(y)) for x, y in it["points"]]
                points += len(pts)
                if not pts or points > MAX_POINTS:
                    raise ValueError("trait invalide")
                out.append({"type": kind, "color": color, "width": min(max(float(it["width"]), 1), 80),
                            "points": [[x, y] for x, y in pts]})
            elif kind == "text":
                text = str(it["text"])[:100]
                out.append({"type": kind, "color": color, "text": text, "x": float(it["x"]), "y": float(it["y"]),
                            "size": min(max(float(it["size"]), 8), 300)})
            elif kind == "sticker":
                if it["shape"] not in STICKERS:
                    raise ValueError("forme inconnue")
                out.append({"type": kind, "color": color, "shape": it["shape"], "x": float(it["x"]),
                            "y": float(it["y"]), "size": min(max(float(it["size"]), 8), 600)})
            else:
                raise ValueError("type inconnu")
        return out
    except (KeyError, TypeError, ValueError) as e:
        raise ValueError(f"dessin invalide : {e}")


def _sticker_points(shape: str, cx: float, cy: float, r: float) -> list[tuple[float, float]]:
    if shape == "square":
        return [(cx - r, cy - r), (cx + r, cy - r), (cx + r, cy + r), (cx - r, cy + r)]
    if shape == "triangle":
        return [(cx, cy - r), (cx + r, cy + r * 0.8), (cx - r, cy + r * 0.8)]
    if shape == "star":
        return [(cx + (r if i % 2 == 0 else r * 0.4) * math.sin(i * math.pi / 5),
                 cy - (r if i % 2 == 0 else r * 0.4) * math.cos(i * math.pi / 5)) for i in range(10)]
    # heart: parametric curve
    return [(cx + r * 16 * math.sin(t) ** 3 / 17,
             cy - r * (13 * math.cos(t) - 5 * math.cos(2 * t) - 2 * math.cos(3 * t) - math.cos(4 * t)) / 17 + r * 0.1)
            for t in (i * math.pi / 30 for i in range(60))]


def draw_overlay(img: Image.Image, overlay: list[dict]) -> None:
    """Draw without anti-aliasing so the result only contains palette colors."""
    draw = ImageDraw.Draw(img)
    for it in overlay:
        color = COLORS[it["color"]]
        if it["type"] == "stroke":
            pts, w = [tuple(p) for p in it["points"]], round(it["width"])
            if len(pts) > 1:
                draw.line(pts, fill=color, width=w, joint="curve")
            r = w / 2
            for x, y in (pts[0], pts[-1]) if len(pts) > 1 else pts:
                draw.ellipse((x - r, y - r, x + r, y + r), fill=color)
        elif it["type"] == "text":
            font = ImageFont.load_default(size=round(it["size"]))
            draw.text((it["x"], it["y"]), it["text"], font=font, fill=color, anchor="lm")
        else:
            x, y, r = it["x"], it["y"], it["size"] / 2
            if it["shape"] == "circle":
                draw.ellipse((x - r, y - r, x + r, y + r), fill=color)
            else:
                draw.polygon(_sticker_points(it["shape"], x, y, r), fill=color)


def load_image(data: bytes) -> Image.Image:
    img = ImageOps.exif_transpose(Image.open(io.BytesIO(data)))
    return img.convert("RGB")


def adjust(img: Image.Image, params: EditParams) -> Image.Image:
    """Rotate, crop to 800x480 and apply brightness/contrast. Full color, not yet quantized."""
    img = img.convert("RGB")
    if params.rotate % 360:
        img = img.rotate(-params.rotate, expand=True)
    img = _crop_to_panel(img, params.crop)
    if params.brightness != 1.0:
        img = ImageEnhance.Brightness(img).enhance(params.brightness)
    if params.contrast != 1.0:
        img = ImageEnhance.Contrast(img).enhance(params.contrast)
    if params.mode == "drawing":
        # Per-channel stretch: paper (the brightest bulk) -> white, also fixing color casts; ink stays dark.
        img = ImageOps.autocontrast(img, cutoff=(1, 5))
    return img


def show(adjusted: Image.Image, params: EditParams) -> Image.Image:
    """What the app displays: the adjusted picture, with the author label if requested."""
    out = adjusted.copy()
    if label_shown(params):
        _draw_author(out, params.author)
    draw_overlay(out, params.overlay)
    return out


def _compress_to_panel_range(img: Image.Image, measured) -> Image.Image:
    """Map 0..255 onto what the panel can show between its measured black and white."""
    black = np.array(measured[0], dtype=np.float32)
    white = np.array(measured[1], dtype=np.float32)
    arr = np.asarray(img, dtype=np.float32) / 255.0
    return Image.fromarray(np.rint(black + arr * (white - black)).astype(np.uint8), "RGB")


@dataclass(frozen=True)
class Tone:
    """Tone mapping of photos before dithering. The defaults leave the image untouched."""

    strength: float = 0.0  # 0 = linear, 1 = strong S-curve
    midpoint: float = 0.5  # where shadows end and highlights begin (0..1)
    shadow_boost: float = 0.0  # lifts dark tones (0..1)
    highlight_compress: float = 0.0  # higher = flatter top of the curve is avoided, so highlights keep detail
    saturation: float = 1.0  # chroma multiplier, to offset the muted panel colors

    @property
    def active(self) -> bool:
        return self != Tone()

    def key(self) -> str:
        """Short stable id, part of the panel file version."""
        return hashlib.sha1(repr(self).encode()).hexdigest()[:6]


def _tone_curve(y: np.ndarray, t: Tone) -> np.ndarray:
    """Luminance 0..1 -> 0..1. Power curves meet at the midpoint (S shape); 0, midpoint and 1 stay fixed."""
    m = min(max(t.midpoint, 0.05), 0.95)
    p_low = 1 + 2 * max(t.strength, 0.0)
    p_high = 1 + (p_low - 1) / (1 + max(t.highlight_compress, 0.0))
    low = m * (np.clip(y, 0, m) / m) ** p_low
    high = 1 - (1 - m) * (np.clip(1 - y, 0, 1 - m) / (1 - m)) ** p_high
    out = np.where(y <= m, low, high)
    return out + max(t.shadow_boost, 0.0) * out * (1 - out) ** 2


def tone_map(img: Image.Image, t: Tone) -> Image.Image:
    if not t.active:
        return img
    arr = np.asarray(img, dtype=np.float32) / 255.0
    weights = np.array([0.2126, 0.7152, 0.0722], dtype=np.float32)
    luma = arr @ weights
    arr = arr * (_tone_curve(luma, t) / np.maximum(luma, 1e-4))[..., None]
    if t.saturation != 1.0:
        gray = (arr @ weights)[..., None]
        arr = gray + (arr - gray) * t.saturation
    return Image.fromarray(np.rint(np.clip(arr, 0, 1) * 255).astype(np.uint8), "RGB")


def quantize(adjusted: Image.Image, params: EditParams, measured=None, tone: Tone = Tone()) -> Image.Image:
    """Return an 800x480 'P' image whose indices follow PALETTE.

    With a measured palette, photos are dithered against the colors the panel really
    shows, so error diffusion matches the output. "exact" and "drawing" keep the
    theoretical palette because their pixels are meant to be palette colors already.
    `tone` is applied to photos ("dither" mode) only.
    """
    if params.mode == "dither":
        adjusted = tone_map(adjusted, tone)
    if measured and params.mode == "dither":
        img = _compress_to_panel_range(adjusted, measured)
        out = img.quantize(palette=_palette_image(measured), dither=Image.Dither.FLOYDSTEINBERG)
    else:
        dither = Image.Dither.FLOYDSTEINBERG if params.mode == "dither" else Image.Dither.NONE
        out = adjusted.quantize(palette=_palette_image(), dither=dither)
    out.putpalette(_palette_image().getpalette())  # indices are the contract; show theoretical colors
    if label_shown(params):
        # Draw after quantizing so the overlay stays crisp and in-palette.
        rgb = out.convert("RGB")
        _draw_author(rgb, params.author)
        out = rgb.quantize(palette=_palette_image(), dither=Image.Dither.NONE)
    if params.overlay:
        rgb = out.convert("RGB")
        draw_overlay(rgb, params.overlay)
        out = rgb.quantize(palette=_palette_image(), dither=Image.Dither.NONE)
    return out


def render(img: Image.Image, params: EditParams, measured=None) -> Image.Image:
    """Return an 800x480 'P' image using only the six panel colors."""
    return quantize(adjust(img, params), params, measured)


def to_png(img: Image.Image) -> bytes:
    buf = io.BytesIO()
    img.convert("RGB").save(buf, format="PNG")
    return buf.getvalue()


def to_panel_buffer(img: Image.Image) -> bytes:
    """Pack to 4 bits/pixel (high nibble = left pixel), row-major, 192000 bytes."""
    codes = np.array([c for _, _, c in PALETTE], dtype=np.uint8)
    idx = np.asarray(img.convert("P"), dtype=np.uint8)
    nat = codes[idx]
    return ((nat[:, 0::2] << 4) | nat[:, 1::2]).tobytes()


def flip_panel_buffer(buf: bytes) -> bytes:
    """Rotate a packed buffer by 180 degrees: reverse the pixel order, i.e. the bytes and the nibbles in each."""
    return bytes(((b & 0x0F) << 4) | (b >> 4) for b in reversed(buf))


def flip_png(png: bytes) -> bytes:
    return to_png(Image.open(io.BytesIO(png)).rotate(180))
