# Atchou – Tasks

Order: MVP server + app first (no auth, no frame), then scheduling, auth,
deployment, firmware.

## Phase 1 – MVP (no auth, no frame)
1. ✅ **Server scaffold**: FastAPI, SQLite, config file, data dir, Dockerfile-ready layout.
2. ✅ **Image pipeline v0**: resize/crop to 800×480, Floyd–Steinberg dither to the
   6-color palette, PNG preview. CLI tool for experimenting. (Palette tuned
   against the real panel later.)
3. ✅ **Post API v0**: upload (image + author + options), list, get thumbnail/preview,
   delete, author suggestions. Open endpoints (no auth yet).
4. ✅ **Android: project + upload flow**: send screen, author field with
   suggestions, send, show server preview.
5. ✅ **Android: history** (grid, delete, badges, "Prochainement", detail screen): gallery of all posts, delete.
6. ✅ (after a photo: full-screen crop box to move/pinch/rotate, then on the send screen: rotate, pinch/drag crop, brightness/contrast, show-on date, pin, exclude done on the send screen; post detail screen from the history (author, show author, pin, exclude, show-on date, redraw on the clean picture via `/posts/{id}/image?overlay=false`) and "Prochainement" (from `/schedule`) done, server side: deterministic cycle rotation + `GET /schedule` and the drawing overlay done; first-take brush/eraser/text/shapes/undo on the crop screen done — not yet tested on a device) **Android: editor**: crop (5:3), rotate, brightness/contrast, author-overlay
   toggle (overlay rendered by server), "show on date", pin, exclude.
7. **Android: paint/text canvas**: 6-color palette, brush, eraser, text; uploads
   as a post (exact palette, no dithering).

4b. ✅ **Android: camera-first start screen**: CameraX viewfinder + shutter,
    flip, gallery picker (secondary), history button; capture goes to the send screen.
    Also done: dimmed overlay showing the cropped area; UI locked to portrait with
    labels and crop box rotating with the phone (like a stock camera app).
4c. ✅ **Android: drawing mode**: Photo/Drawing toggle on the camera; for
    drawings auto-detect the sheet's corners and perspective-correct it to a flat
    5:3 image (on-device, e.g. OpenCV or ML Kit Document Scanner), with manual
    corner adjustment as fallback; boost contrast/white balance for paper.
    Done with the ML Kit Document Scanner (needs Play Services; its UI covers
    auto-detect, manual corners and paper cleanup). Verified in the emulator.
7b. ✅ (existing screens) **French everywhere**: all user-facing text in French (app UI strings moved to
    `strings.xml` with a French default, server error messages, any text rendered
    on the image such as paint-canvas/text tool labels, Google sign-in prompts).
    Existing app screens and server messages are translated; new strings must go in
    `strings.xml` in French (Google sign-in and canvas tool labels still to do).

## Phase 2 – Frame-facing server logic
8. ✅ **Scheduler**: day queue (newest first, overflow to next days), decay-weighted
   rotation pool, pin/exclude; unit tests.
9. ✅ **Frame API**: device token, current image + ETag, native packed buffer,
   battery report, `next_wake_at` logic (quiet/busy/scheduled, clamps); unit tests.
10. ✅ **Frame simulator script** that polls like the firmware would.

## Phase 3 – Hardening and deployment
11. ✅ (needs a Google client ID to try on a device) **Auth**: Google ID-token verification, email allowlist in config,
    Google Sign-In in the app. TOML config file (`config.example.toml`); the app is
    signed in with Google and the server issues its own session token.
12. ✅ (not yet run on a real VPS) **Deployment**: Docker image, docker-compose + Caddy (HTTPS), Ansible playbook, restic backups to Backblaze B2. See `deploy/README.md`.
13. **Palette tuning** against the physical panel; optional dithering for drawings.

## Phase 4 – Firmware
14. 🟡 ESP32-S3 firmware: Wi-Fi, poll, download, display, battery, deep sleep. Builds; needs hardware validation (RTC wake, sleep current).
15. ✅ (set `[frame] rotation = 180` in config.toml; deployed config has it) **Flip the frame image by 180°**: the frame hangs upside-down, so rotate what is sent
    to it (server `panel.bin`/`.png` at render time, or the firmware when drawing; keep the app
    previews upright). Make it a setting so the mounting orientation can change.

16. ✅ (not yet tried on a device/VPS; Android update prompt in `ui/update/UpdatePrompt.kt`) **APK distribution + in-app update**:
    - Server: `GET /api/app/latest` (no auth) returns `{versionCode, versionName, url, sha256}` read from
      a `latest.json` next to the APK in a data dir (`app_dir`, mounted in docker-compose); `GET /app/atchou.apk`
      serves the signed release APK. A CLI/script (`publish-apk`) copies the APK in and writes `latest.json`.
    - Server: public landing page at `https://atchou.lasarriette.be/` (French, simple): download button,
      current version, install steps (allow unknown sources), via a static HTML route or Caddy `file_server`.
    - Android: on start, compare `BuildConfig.VERSION_CODE` with `/api/app/latest`; if newer, offer
      "Mise à jour disponible" and download then install via `PackageInstaller`/`ACTION_VIEW` (needs
      `REQUEST_INSTALL_PACKAGES`, `FileProvider`); verify sha256. Bump `versionCode` on each release
      and keep the same signing key (updates fail otherwise).
    - Deploy: Ansible role/task to upload the APK + `latest.json`; document the release steps in `deploy/README.md`.
    - Tests: server unit tests for the version endpoint and APK route.

17. ✅ **Offline outbox**: when a send fails because the server is unreachable (or answers 5xx), the post is
    saved on the phone and WorkManager uploads it once online (exponential backoff); the history shows
    "N publications en attente". 4xx answers are not retried. Verified on a device.

## Open decisions
- Final rotation decay formula and default slot times.
- Image upload size limit (the app currently downscales to 1600 px; no server cap).
- Low-battery overlay: done (badge < 15 %, charge screen < 5 %).
- Verify the panel's native color codes (currently from memory).
- Decided: Android min SDK 28.
