"""Public APK distribution: landing page, download, and the version the app checks to self-update."""

import html
import json
from pathlib import Path

from fastapi import APIRouter, HTTPException
from fastapi.responses import FileResponse, HTMLResponse

APK_NAME = "atchou.apk"
STATIC = Path(__file__).parent / "static"
ICONS = {"favicon.svg": "image/svg+xml", "favicon.ico": "image/x-icon", "apple-touch-icon.png": "image/png"}

PAGE = """<!doctype html>
<html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Atchou</title>
<link rel="icon" href="/favicon.svg" type="image/svg+xml">
<link rel="icon" href="/favicon.ico" sizes="48x48">
<link rel="apple-touch-icon" href="/apple-touch-icon.png">
<style>
body{{font-family:system-ui,sans-serif;max-width:32rem;margin:2rem auto;padding:0 1rem;line-height:1.5;color:#222}}
a.btn{{display:inline-block;background:#2e7d32;color:#fff;padding:.9rem 1.4rem;border-radius:.5rem;text-decoration:none;font-size:1.1rem}}
small{{color:#666}}
</style></head><body>
<h1>Atchou</h1>
<p>L'application pour envoyer des photos et des dessins sur le cadre de la famille.</p>
{body}
</body></html>"""

INSTALL = """<ol>
<li>Ouvrez cette page sur votre téléphone Android.</li>
<li>Appuyez sur « Télécharger l'application ».</li>
<li>Ouvrez le fichier téléchargé. Si Android le demande, autorisez l'installation depuis ce navigateur.</li>
<li>Ensuite, l'application vous proposera elle-même les mises à jour.</li>
</ol>"""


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
    def landing():
        info = latest()
        if info is None:
            body = "<p>Aucune version n'est disponible pour le moment.</p>"
        else:
            body = (
                f'<p><a class="btn" href="/app/{APK_NAME}">Télécharger l\'application</a></p>'
                f"<p><small>Version {html.escape(str(info['versionName']))}</small></p>"
                f"<h2>Installation</h2>{INSTALL}"
            )
        return PAGE.format(body=body)

    return router
