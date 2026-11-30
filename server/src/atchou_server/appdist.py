"""Public APK distribution: landing page, download, and the version the app checks to self-update."""

import html
import json
from pathlib import Path

from fastapi import APIRouter, HTTPException, Request
from fastapi.responses import FileResponse, HTMLResponse

APK_NAME = "atchou.apk"
STATIC = Path(__file__).parent / "static"
ICONS = {"favicon.svg": "image/svg+xml", "favicon.ico": "image/x-icon", "apple-touch-icon.png": "image/png"}

PAGE = """<!doctype html>
<html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>Atchou</title>
<link rel="icon" href="/favicon.svg" type="image/svg+xml">
<link rel="icon" href="/favicon.ico" sizes="48x48">
<link rel="apple-touch-icon" href="/apple-touch-icon.png">
<style>
:root{{--bg:#fff;--fg:#1f1b18;--muted:#675a52;--card:#f4f4f5;--accent:#b84a24;--on-accent:#fff;--teal:#276b5c}}
@media (prefers-color-scheme:dark){{:root{{--bg:#1e1b19;--fg:#eae1db;--muted:#bfaea4;--card:#2b2623;--accent:#ffb59b;--on-accent:#5a1e05;--teal:#8fd5c3}}}}
body{{font-family:system-ui,sans-serif;max-width:34rem;margin:0 auto;padding:2.5rem 1.25rem 3rem;line-height:1.55;background:var(--bg);color:var(--fg)}}
header{{display:flex;align-items:center;gap:1rem}}
header img{{width:4rem;height:4rem}}
h1{{font-size:2.25rem;margin:0;line-height:1.1}}
h2{{font-size:1.2rem;margin:2.5rem 0 .75rem}}
p{{text-wrap:pretty}}
.lead{{font-size:1.15rem;margin:1.25rem 0 1.75rem}}
a.btn{{display:inline-block;background:var(--accent);color:var(--on-accent);padding:1rem 1.6rem;border-radius:1.5rem;text-decoration:none;font-size:1.15rem;font-weight:600}}
a.btn:focus-visible{{outline:3px solid var(--teal);outline-offset:3px}}
.web{{margin:-.75rem 0 1.75rem}} .web a{{color:var(--accent);font-weight:600}}
.meta{{color:var(--muted);font-size:.95rem;margin:.75rem 0 0}}
ol{{padding-left:1.4rem}} li{{margin:.6rem 0;text-wrap:pretty}}
.note{{background:var(--card);border-radius:1rem;padding:1rem 1.25rem;margin-top:1.25rem}}
.note strong{{color:var(--teal)}}
.qr{{display:flex;gap:1.25rem;align-items:center;background:var(--card);border-radius:1rem;padding:1.25rem}}
.qr svg{{width:9rem;height:9rem;flex:none;border-radius:.5rem}}
.qr p{{margin:0}}
@media (max-width:30rem){{.qr{{flex-direction:column;text-align:center}}}}
</style></head><body>
<header><img src="/favicon.svg" alt="" width="64" height="64"><h1>Atchou</h1></header>
<p class="lead">L'application pour envoyer des photos et des dessins sur le cadre de la famille.</p>
<p class="web">Sans installer : <a href="/web/">ouvrir la version web</a></p>
{body}
</body></html>"""

INSTALL = """<h2>Installation</h2>
<ol>
<li>Appuyez sur « Télécharger l'application ».</li>
<li>Ouvrez le fichier téléchargé.</li>
<li>Android peut afficher un avertissement : <strong>c'est normal</strong>, l'application vient de la famille. Appuyez sur « Paramètres » puis autorisez l'installation depuis cette source, et revenez en arrière.</li>
<li>Appuyez sur « Installer ». Les mises à jour suivantes se proposent toutes seules dans l'application.</li>
</ol>
<div class="note"><strong>Un souci ?</strong> Si rien ne se passe, ouvrez cette page avec Chrome, puis réessayez.</div>"""


def human_size(n: int) -> str:
    return f"{n / 1_000_000:.0f} Mo" if n >= 1_000_000 else f"{max(n // 1000, 1)} Ko"


def qr_svg(url: str) -> str:
    import io

    import segno

    out = io.BytesIO()
    segno.make(url, error="m").save(out, kind="svg", xmldecl=False, svgns=True, border=2, scale=4, omitsize=True)
    return out.getvalue().decode()


def make_router(data_dir: Path) -> APIRouter:
    router = APIRouter()
    app_dir = data_dir / "app"

    def latest() -> dict | None:
        try:
            info = json.loads((app_dir / "latest.json").read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return None
        return info if (app_dir / APK_NAME).is_file() else None

    @router.get("/api/app/latest")
    def app_latest():
        info = latest()
        if info is None:
            raise HTTPException(404, "aucune version disponible")
        return {
            "versionCode": int(info["versionCode"]),
            "versionName": str(info["versionName"]),
            "sha256": str(info["sha256"]),
            "url": f"/app/{APK_NAME}",
        }

    @router.get(f"/app/{APK_NAME}")
    def app_apk():
        if latest() is None:
            raise HTTPException(404, "aucune version disponible")
        return FileResponse(
            app_dir / APK_NAME,
            media_type="application/vnd.android.package-archive",
            filename=APK_NAME,
        )

    for icon_name, icon_type in ICONS.items():
        router.add_api_route(
            f"/{icon_name}",
            lambda icon_name=icon_name, icon_type=icon_type: FileResponse(STATIC / icon_name, media_type=icon_type),
            methods=["GET"],
            include_in_schema=False,
        )

    @router.get("/", response_class=HTMLResponse)
    def landing(request: Request):
        info = latest()
        if info is None:
            return PAGE.format(body="<p>Aucune version n'est disponible pour le moment.</p>")
        size = human_size((app_dir / APK_NAME).stat().st_size)
        button = (
            f'<p><a class="btn" href="/app/{APK_NAME}">Télécharger l\'application</a></p>'
            f'<p class="meta">Version {html.escape(str(info["versionName"]))} · {size} · Android</p>'
        )
        if "android" in request.headers.get("user-agent", "").lower():
            return PAGE.format(body=button + INSTALL)
        host = request.headers.get("host", "")
        scheme = "http" if host.startswith(("localhost", "127.")) or host.startswith("testserver") else "https"
        qr = (
            f'<div class="qr">{qr_svg(f"{scheme}://{host}/")}'
            "<p><strong>L'application est pour téléphone Android.</strong> "
            "Scannez ce code avec votre téléphone pour ouvrir cette page dessus.</p></div>"
        )
        return PAGE.format(body=qr + "<h2>Sur ordinateur ?</h2>" + button + INSTALL)

    return router
