"""Prepare a release APK for the server: copies it to OUT_DIR/atchou.apk and writes latest.json.

usage: python scripts/publish_apk.py app-release.apk --version-code 2 --version-name 1.1 [--out ../deploy/ansible/files/app]
"""

import argparse
import hashlib
import json
import shutil
from pathlib import Path

ap = argparse.ArgumentParser()
ap.add_argument("apk", type=Path)
ap.add_argument("--version-code", type=int, required=True)
ap.add_argument("--version-name", required=True)
ap.add_argument("--out", type=Path, default=Path("../deploy/ansible/files/app"))
a = ap.parse_args()

a.out.mkdir(parents=True, exist_ok=True)
shutil.copyfile(a.apk, a.out / "atchou.apk")
sha = hashlib.sha256(a.apk.read_bytes()).hexdigest()
(a.out / "latest.json").write_text(
    json.dumps({"versionCode": a.version_code, "versionName": a.version_name, "sha256": sha}, indent=2) + "\n"
)
print(f"Published {a.out} (versionCode {a.version_code}, sha256 {sha[:12]}…)")
