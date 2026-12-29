"""Generate a valid AltStore / SideStore source feed (`apps.json`) for iOS sideload auto-updates."""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
from pathlib import Path

DEFAULT_REPO = "kznkutsubyo/remote-pc-control"


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        while True:
            chunk = fh.read(262144)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def build_altstore_feed(
    *,
    version: str,
    ipa_path: Path | None = None,
    download_url: str = "",
    repo: str = DEFAULT_REPO,
    release_date: str = "",
    release_notes: str = "",
    ipa_size: int | None = None,
    ipa_sha256: str = "",
) -> dict:
    clean_ver = version.lstrip("vV") or "2.5.0"
    tag = f"v{clean_ver}"
    actual_size = int(ipa_size if ipa_size is not None else (ipa_path.stat().st_size if ipa_path and ipa_path.is_file() else 0))
    actual_sha = (ipa_sha256 or (sha256_file(ipa_path) if ipa_path and ipa_path.is_file() else "")).lower()
    dl_url = download_url or f"https://github.com/{repo}/releases/download/{tag}/PCPhoneRemote-{tag}.ipa"
    icon_url = f"https://raw.githubusercontent.com/{repo}/{tag}/pc-phone-remote/assets/app_icon_512.png"
    iso_date = release_date or dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    desc = (release_notes or (
        "Control Windows & Linux PCs over local HTTPS or E2E-encrypted Relay v2: "
        "Live MJPEG screen & tap, multi-app audio mixer, wireless touchpad, Unicode keyboard, "
        "2 GB streaming file transfers, Wake-on-LAN, Siri Shortcuts, WidgetKit, and Face ID unlock."
    )).strip()

    version_entry: dict = {
        "version": clean_ver,
        "date": iso_date,
        "localizedDescription": desc[:2000],
        "downloadURL": dl_url,
        "size": actual_size,
        "minOSVersion": "16.0",
    }
    if actual_sha:
        version_entry["sha256"] = actual_sha

    return {
        "name": "PC Phone Remote",
        "identifier": "com.pcphoneremote.altstore",
        "subtitle": "OLED Minimal PC Remote, Live Screen, Studio Pro & Face ID Unlock",
        "description": "Official AltStore & SideStore feed for PC Phone Remote Pro.",
        "iconURL": icon_url,
        "website": f"https://github.com/{repo}",
        "tintColor": "#6D5EF6",
        "featuredApps": ["com.pcphoneremote.ios"],
        "apps": [
            {
                "name": "PC Phone Remote",
                "bundleIdentifier": "com.pcphoneremote.ios",
                "developerName": "PC Phone Remote",
                "subtitle": "Remote control, Live Screen & Face ID Windows/Linux unlock",
                "localizedDescription": desc[:4000],
                "iconURL": icon_url,
                "tintColor": "#6D5EF6",
                "category": "utilities",
                "versions": [version_entry],
                "appPermissions": {
                    "entitlements": [],
                    "privacy": {
                        "NSCameraUsageDescription": "Scan pairing and Windows Unlock QR codes displayed on your PC.",
                        "NSFaceIDUsageDescription": "Verify your identity before unlocking your PC remotely.",
                        "NSLocalNetworkUsageDescription": "Discover and control your PC on the local Wi-Fi network.",
                    },
                },
            }
        ],
        "news": [],
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate AltStore / SideStore apps.json feed")
    parser.add_argument("--version", required=True, help="Release version, e.g. 2.5.0")
    parser.add_argument("--ipa", type=Path, default=None, help="Path to built .ipa file")
    parser.add_argument("--output", type=Path, required=True, help="Destination apps.json path")
    parser.add_argument("--repo", default=DEFAULT_REPO)
    parser.add_argument("--notes-file", type=Path, default=None)
    args = parser.parse_args()

    notes = ""
    if args.notes_file and args.notes_file.is_file():
        notes = args.notes_file.read_text("utf-8", errors="replace")

    feed = build_altstore_feed(
        version=args.version,
        ipa_path=args.ipa,
        repo=args.repo,
        release_notes=notes,
    )
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(feed, ensure_ascii=False, indent=2) + "\n", "utf-8")
    print(f"Wrote AltStore/SideStore feed to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
