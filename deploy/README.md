# Deploying Atchou

Docker + Caddy (automatic HTTPS) on a Debian/Ubuntu VPS, provisioned with Ansible.
Daily off-site backups (restic to Backblaze B2).

## Prerequisites
1. A Debian/Ubuntu VPS with root SSH access. If it has no sudo user yet, run the bootstrap step below.
2. A DNS `A` record: `atchou.lasarriette.be` → the VPS IP (before the first run, otherwise certificate issuance fails).
3. The `ghcr.io/victorjoos/atchou-server` package set to public (the VPS pulls it without logging in).
4. A private Backblaze B2 bucket and an application key (the S3 endpoint is shown on the bucket page).

## Configuration (git-ignored files)
```sh
cd deploy/ansible
cp inventory.example.yml inventory.yml   # VPS IP / user
cp vars.example.yml vars.yml             # domain, tokens, B2, restic password
cp ../../server/config.example.toml config.toml   # children, allowed emails, google_client_id
ansible-galaxy collection install -r requirements.yml
```
Use a restricted service account rather than the default `firebase-adminsdk` one (which has broad project access): create `atchou-fcm-sender` with only the role **Firebase Cloud Messaging API Admin** (`roles/firebasecloudmessaging.admin`, enough to send):
```sh
P=atchou-lasarriette
gcloud iam service-accounts create atchou-fcm-sender --project $P --display-name "Atchou FCM sender"
gcloud projects add-iam-policy-binding $P --member serviceAccount:atchou-fcm-sender@$P.iam.gserviceaccount.com --role roles/firebasecloudmessaging.admin
gcloud iam service-accounts keys create deploy/ansible/firebase-service-account.json --iam-account atchou-fcm-sender@$P.iam.gserviceaccount.com
```
Then delete the old `firebase-adminsdk` key (Cloud console → IAM & Admin → Service accounts → Keys).

Optional, for push notifications: save the service-account key as `deploy/ansible/firebase-service-account.json` (git-ignored; Firebase console → Project settings → Service accounts). The `app` role copies it to `/opt/atchou/` (mode 0400, owned by the container user 10001), mounts it read-only and sets `ATCHOU_FCM_SERVICE_ACCOUNT`; without the file, notifications stay disabled.

Keep the restic password somewhere safe: without it the backups are unrecoverable.

## First-time setup (fresh VPS, root only)
Creates `admin_user` (from `vars.yml`) with sudo, reusing root's `authorized_keys`:
```sh
cd deploy/ansible
ansible-playbook bootstrap.yml -e @vars.yml -e ansible_user=root
ssh victor@<vps-ip> sudo whoami   # prints "root"
```
Then set `ansible_user` in `inventory.yml` to that user and use the deploy step below.

## Build and push the image
GitHub Actions (`.github/workflows/server-image.yml`) runs the server tests, then builds and pushes
`ghcr.io/victorjoos/atchou-server` on every push to `main` that touches `server/` (tags: short git SHA + `latest`).
It can also be started manually from the Actions tab. The tag to deploy is shown in the package page.

Manual fallback from a machine with Docker:
```sh
echo $GHCR_TOKEN | docker login ghcr.io -u victorjoos --password-stdin   # classic token with write:packages
deploy/build.sh
```

## Deploy
```sh
cd deploy/ansible
ansible-playbook site.yml -e @vars.yml                              # everything (base + app + backup)
ansible-playbook site.yml -e @vars.yml -e atchou_image_tag=<sha>    # a specific version
ansible-playbook site.yml -e @vars.yml --tags app                   # a single role
```
The playbook is idempotent: re-run it to update the image or the config.

## After the first deployment
- Register a frame (the token is shown only once):
  `ssh vps 'cd /opt/atchou && sudo docker compose exec atchou python -m atchou_server.cli add-device living-room'`
- To keep a test token, save it in `deploy/ansible/test-device.token` (git-ignored) and check the frame path with:
  `cd server && uv run python scripts/frame_sim.py --token "$(cat ../deploy/ansible/test-device.token)" --url https://atchou.lasarriette.be --once`
  (`HTTP 204` = no post to show yet, `HTTP 200` = image received). Use a separate token for the real frame.
  New token: `ssh <user>@<vps> 'cd /opt/atchou && sudo docker compose exec atchou python -m atchou_server.cli add-device <name>'` (shown only once).
- In the app, set the server URL to `https://atchou.lasarriette.be`.
- Notifications: the release APK needs `google-services.json` (see below); the debug app id `be.lasarriette.atchou.debug` needs its own Android app in Firebase.
- The Google Android client must include the SHA-1 of the release signing key.

## Publishing a new app version
`https://atchou.lasarriette.be/` is a public download page; the app checks `/api/app/latest` on start and offers the update.
1. Bump `versionCode` (must increase) and `versionName` in `app/app/build.gradle.kts`.
2. Build the signed release (`ATCHOU_KEYSTORE*` variables) with the **same key every time**, otherwise Android refuses the update:
   `cd app && ./gradlew :app:assembleRelease`
3. Prepare and deploy:
   ```sh
   cd server && uv run python scripts/publish_apk.py ../app/app/build/outputs/apk/release/app-release.apk --version-code 2 --version-name 1.1
   cd ../deploy/ansible && ansible-playbook site.yml -e @vars.yml --tags app
   ```
   (the APK is stored in `/opt/atchou/data/app`, no container restart needed).

## Release APK and Firebase
The workflow `.github/workflows/app-apk.yml` writes `app/app/google-services.json` from the GitHub secret `GOOGLE_SERVICES_JSON_BASE64` (`base64 -w0 google-services.json`, add under Settings → Secrets → Actions). The file is git-ignored by design; if the secret is missing the build continues without push support (warning).

## Backups and restore
Systemd timer `atchou-backup.timer` (03:30): consistent SQLite snapshot + `posts/`, retention 14 daily / 8 weekly / 12 monthly.
```sh
sudo systemctl start atchou-backup.service      # run manually
sudo bash -c 'set -a; . /etc/atchou-backup.env; restic snapshots'
# Restore: stop the stack, then
#   restic restore latest --target /tmp/restore ; copy into /opt/atchou/data ; restart
```

## Google Play upload (internal testing)

`.github/workflows/app-apk.yml` uploads the signed `.aab` to the Play **internal** track
(release status `completed`) whenever it builds a release (push to `main` that bumps
`versionCode`, or manual run). It is skipped, without failing, if the secret is not set.

One-time setup:

1. Play Console: make sure the app `be.lasarriette.atchou` exists and the first build was uploaded manually (the API cannot create the first release).
2. Cloud Console > APIs & Services > Library: enable **Google Play Android Developer API**.
3. IAM & Admin > Service accounts > Create: name `play-publisher`, grant **no** project roles.
4. Open the service account > Keys > Add key > Create new key > **JSON**; a file is downloaded.
5. Play Console > Users and permissions > Invite new users: the service account e-mail, app permission **Release to testing tracks** only, for Atchou.
6. GitHub > Settings > Secrets and variables > Actions > **Secrets**: add `PLAY_SERVICE_ACCOUNT_JSON` with the full JSON file content (raw, not base64). Then delete the downloaded file.
