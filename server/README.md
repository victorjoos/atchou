# Atchou server

```
uv sync
ATCHOU_KID_NAMES="Emma,Luca" uv run uvicorn atchou_server.app:create_app --factory --reload
uv run pytest
```

Env: `ATCHOU_DATA_DIR` (default `./data`), `ATCHOU_CONFIG` (default `<data dir>/config.toml`). API docs at `/docs`.

## Configuration

Copy `config.example.toml` to `<data dir>/config.toml`: children's names (author suggestions), Google client ID,
email allowlist and scheduling options. `ATCHOU_*` env vars (e.g. `ATCHOU_KID_NAMES`, `ATCHOU_ALLOWED_EMAILS`,
`ATCHOU_GOOGLE_CLIENT_ID`) override the file.

## Auth

Auth is enforced only when `google_client_id` is set; without it everything is open (local dev). The app signs in
with Google, sends the ID token to `POST /auth/google`, and gets back our own signed session token
(`session_days`, default 30; secret in `<data dir>/session_secret`) that it sends as `Authorization: Bearer`.
Only emails in `allowed_emails` are admitted; removing one locks that account out immediately. The post's `sender`
is the signed-in account's first name; `author` is the optional "drawn by" name (a child using a parent's phone).
A post's `overlay` (`POST /posts`, `POST /preview`, `PATCH /posts/{id}`) is a JSON list of drawings in panel pixels
(800x480) kept apart from the photo so it can be re-edited: `{"type":"stroke","color","width","points":[[x,y]..]}`,
`{"type":"text","color","text","x","y","size"}` and `{"type":"sticker","color","shape":"heart|star|circle|square|triangle","x","y","size"}`;
colors are the palette names (black, white, yellow, red, blue, green). `/frame/*` uses device tokens only.

Creating the Google client ID (Google Cloud Console, one project):
1. APIs & Services > OAuth consent screen: type External, add the family emails as test users.
2. Credentials > Create credentials > OAuth client ID > **Web application**: its client ID is `google_client_id`
   (the app fetches it from `/auth/config`).
3. Create a second client ID of type **Android**: package `be.lasarriette.atchou` and the SHA-1 of the signing key
   (debug: `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android`;
   add the release key's SHA-1 later). Nothing from this one goes in the code.

## Web app and admin

The server serves a web app at `/web/` (history, upcoming, send a photo, admin). It signs in with Google, using the same allowlist as the app (`[auth] allowed_emails`). Add `https://<host>` to the Authorized JavaScript origins of the Web OAuth client.

`/admin/*` is limited to the emails in `[auth] admin_emails` (config only). Settings edited there (children, allowed emails, schedule) are stored in `data/settings.json` and override config.toml. The access log page reads the Caddy JSON log at `ATCHOU_ACCESS_LOG` (default `/caddy-logs/access.log`).

### Several frames

Each frame has its own rotation and shows only the posts sent to it. In the admin page, assign users (emails) to each frame: a user assigned to some frames only sees those frames and their posts, and a user assigned to none (and every admin) sees all frames. When sending, users with several frames pick the target frames (default: all of theirs); the API takes `frames` (JSON list of frame ids) on `POST /posts` and `PATCH /posts/{id}`, and `GET /frames` lists the frames the user may send to.

## Frame API and scheduling

Register a frame (prints its token once; only a hash is stored):
`uv run python -m atchou_server.cli add-device salon`

The frame calls `GET /frame/image?battery=87&battery_mv=3900[&format=png]` with `Authorization: Bearer <token>`
and `If-None-Match`. Responses: `200` packed 4-bit buffer (or PNG), `304`, or `204` (nothing posted yet); all carry
`X-Next-Wake-At` and `X-Server-Time` (UTC). Simulator: `uv run python scripts/frame_sim.py --token TOKEN [--once]`.

Scheduling env vars (defaults): `ATCHOU_TIMEZONE` (Europe/Brussels), `ATCHOU_SLOTS` (06:00,15:00),
`ATCHOU_WINDOW_START`/`ATCHOU_WINDOW_END` (06:00/22:00), `ATCHOU_BUSY_INTERVAL_MIN` (60),
`ATCHOU_MIN_WAKE_MIN`/`ATCHOU_MAX_WAKE_MIN` (15/1440), `ATCHOU_DECAY_HALF_LIFE_DAYS` (365: the chance for a post to
be in a new rotation cycle halves every N days of age; pinned posts are always in).

Rotation is deterministic: quiet-day pictures follow random *cycles* that are drawn once and stored (table
`rotation_state`), so the order can be shown in advance with `GET /schedule?days=7`. A new post goes through the day queue, behind the posts already queued,
and is shown at the frame's next wake (`devices.expected_wake`, which `/schedule` uses as its first time); it joins the cycles after the current one.

`GET /frame-status` (user auth) reports each frame's last contact and battery. `online` turns false when the frame is more than
30 minutes past the wake time the server last gave it (`devices.expected_wake`); the app shows this as a green/red dot.

## Panel color calibration

The server keeps the original image and quantizes when the frame asks, using the measured palette (`data/palette.json`).

1. `uv run python -m atchou_server.calibration pattern`, then short-press KEY: the frame shows the chart.
2. Photograph the screen (daylight, no glare), crop to the screen, landscape.
3. `uv run python -m atchou_server.calibration measure photo.jpg`
4. `uv run python -m atchou_server.calibration clear`, then press KEY: the image uses the measured palette.

`reset` removes the measured palette. In Docker, run the same commands with `docker exec atchou-atchou-1 python -m atchou_server.calibration ...`.
