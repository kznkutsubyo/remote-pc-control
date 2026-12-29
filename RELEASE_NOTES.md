# PC Phone Remote 2.5.0

## What's New

### Design & UX (OLED Minimal / PCPR Duotone Stroke)
- Unified flat OLED Minimal styling with custom Duotone Stroke SVG/vector icons across Desktop Control Center (`/desktop`), Mobile Web PWA (`/app`), Android, and iOS.
- Clean `unslop-anything` static audit (`0` findings across Web, iOS/watchOS, and Android/Wear OS).
- Android `enableEdgeToEdge`, `registerForActivityResult`, virtualized `LazyColumn` with stable keys; iOS `LazyVStack`; responsive hover states (`@media (hover: hover)`) on Web.

### Security, Authentication & Local HTTPS
- **Encrypted Credential Storage**: PIN and device tokens encrypted with `AndroidKeyStore` AES-256-GCM (`SecureProfileStore.kt`) and Apple Keychain (`SecureProfileStore.swift`).
- **Per-Device Revocable Tokens**: One-time PIN exchange issues individual `pcpr_dt_...` Bearer tokens stored only as `SHA-256` hashes in `paired_devices`, with per-device and global revocation in `/desktop`.
- **Local HTTPS with Certificate Pinning & TOFU**: SHA-256 X.509 pinning + Trust-On-First-Use confirmation dialogs on Android and iOS, `; Secure` session cookies, automatic certificate renewal (`server.meta.json`), and non-LAN cleartext blocking.
- **Local Security Audit Feed & Verified Scripts Catalog**: Bounded local ring buffer (`audit_log.json`, `audit.list` / `audit.clear`) logging logins, file transfers, power/process commands, unlocks, and scripts; plus PC-owner-approved `scripts_catalog` editable only from `/desktop` (`scripts.list` / confirmed `scripts.run`).

### Performance, Streaming & Connectivity
- **Native MJPEG Live Screen**: `/api/screen.mjpg` streaming with `mss` fast path, `blake2b` frame deduplication, `X-Monitors` header, and automatic fallback to `screen.capture`.
- **Streaming Large File Transfers (up to 2–4 GiB)**: `POST /api/files/upload` (raw binary, chunked, and streaming `multipart/form-data` with atomic `.tmp` replace & auto-deduplication) and `GET /api/files/download` (`Range` `206` / `416`, `X-PCPR-Stream: 1`) with progress bars and cancellation across Android, iOS, and PWA.
- **Relay v2 (WebSocket + Multi-PC + E2E)**: Zero-dependency RFC 6455 `/agent/ws` channel, multi-PC routing (`/pc/<agent_id>/...`, `RELAY_AGENT_TOKENS`, `/api/agents`), chunked file/MJPEG WS forwarding, and `v2-p256-gcm` (`ECDH P-256 + HKDF-SHA256 + AES-256-GCM`) end-to-end encryption.
- **mDNS / Bonjour Discovery & Wake-on-LAN Progress**: RFC 6762/6763 `_pcphoneremote._tcp.local.` responder (`mdns_helper.py`), Android `NsdManager`, iOS `NWBrowser`, and 24-second live `/health` polling banner with diagnostics and retry.
- **Linux / Wayland Parity & System Doctor**: `xdg-desktop-portal` (`RemoteDesktop` + `ScreenCast` + `Screenshot` via DBus/PipeWire) backend in `linux_support.py`, `app.py --doctor` CLI, and `/desktop` System Doctor card.

### Product Features & Ecosystem
- **PC ↔ Phone Audio Streaming**: Live PC output streaming via `GET /api/audio/stream` (streaming WAV 24 kHz `s16le`, WASAPI Loopback on Windows / PipeWire or PulseAudio on Linux) and Phone Mic → PC playback via `POST /api/audio/mic` & `audio.mic_chunk` (`winmm` `waveOutWrite` ring buffer / `pw-cat` / `pacat` / `aplay`), supported on Android (`AudioTrack` / `AudioRecord`), iOS (`AVAudioEngine`), and PWA (Web Audio API).
- **Advanced Multi-Touch Touchpad & Presenter Mode**: 2-finger scroll/pinch zoom (`zoom`), 3-finger desktop/window swipe (`gesture`), **Drag-Lock** (`drag_start` / `drag_end`), plus Presenter Mode with slide controls, `MM:SS` talk timer, speaker notes, blackout (`B`), and a click-through topmost virtual laser pointer overlay (`presenter_overlay.py`).
- **Mobile Studio Pro Button Editor**: Create, edit, and delete custom `hotkey`/`url` buttons directly from Android, iOS, and PWA (`deck.custom_save` / `deck.custom_delete`; new `app` entries stay restricted to local `/desktop`).
- **Smart Scenarios & Display Profiles**: **Arrived Home (WoL + Unlock)** workflow on Android, iOS (`ArriveHomeIntent`), and PWA; monitor profiles (`primary`, `duplicate`, `extend`, `second_only`), **Night Light** gamma toggle, and display refresh rate switching (`display.modes` / `display.set_refresh_rate`).
- **Tablet Two-Pane & Wearable Companions**: Responsive two-pane layouts for Android tablets (`>= 700dp`), iPadOS (`horizontalSizeClass == .regular`), and wide PWA screens (`>= 860px`); plus standalone **Wear OS** (`pc-phone-remote-android/wear`) and **watchOS** (`pc-phone-remote-ios/Watch`) wrist companion apps.
- **iOS Feature Parity & WidgetKit**: `files.get` share sheet, `files.open_folder`, shared notes, scenes, guarded power actions + shutdown timers, unlock status badges, expanded Siri Shortcuts, and `PCPhoneRemoteWidget`.

### Architecture, Testing, CI & Distribution
- **Code Decomposition**: Split Android `MainActivity.kt` into `data/`, `ui/viewmodel/` (`StateFlow`), `ui/screens/`, `ui/theme/`, and standard `res/values*/strings.xml` with R8-safe `StringResLookup.kt`; replaced ZXing with **CameraX + ML Kit Barcode Scanning** and enabled R8 shrinking. Split iOS `ContentView.swift` into modular view files. Extracted Web UI assets into `pc-phone-remote/web/{desktop,pwa}/*` with `ETag` caching and decomposed `pro_features.py` into domain modules (`screen_control`, `input_control`, `audio_windows`, `display_control`, `process_control`) plus new Stage 4 modules (`audit_and_scripts`, `audio_stream`, `presenter_overlay`).
- **Legacy Route Deprecation**: Added RFC 8594/9745 `Deprecation` / `Sunset` / `Link` headers on `/pair`, `/share`, `/api/command` and documented removal in `pc-phone-remote/API_DEPRECATION.md`.
- **Expanded Tests & CI**: 45 Python unit/integration tests, Android `MockWebServer`/crypto JUnit tests, iOS `PCPhoneRemoteTests` (XCTest), `windows-unlock/smoke-check.ps1` + `-DryRun` / `-Rollback` + `VM_SMOKE_CHECKLIST.md`, JS syntax checks, and `unslop-anything` CI checks.
- **Packaging & Auto-Update**: Optional `--bundle-python-embed` / `-BundlePythonEmbed` self-contained Windows runtime packaging, SHA-256 verified GitHub Release self-update (`SHA256SUMS.txt`), and AltStore / SideStore `apps.json` feed generator (`tools/generate_altstore_feed.py`).

### Previous 2.4.0 Core Features
- Live Unicode keyboard & hotkeys (`SendInput` / `wtype` / `xdotool`), real OS clipboard sync, CoreAudio/`pactl` audio output switcher & per-app mixer, WMI/DDC/CI brightness & screen-off, safe process termination, WoL diagnostics & UAC autofix, system tray QR popup & update checker, and Android Quick Settings Tiles + Home Screen Widget.

## Downloads

- `PCPhoneRemote-v2.5.0.apk`: Android release (with R8 shrinking, CameraX + ML Kit QR, Quick Settings Tiles & Widget).
- `PCPhoneRemote-Wear-v2.5.0.apk`: Wear OS companion app (Lock, Play/Pause, Volume, Wake-on-LAN).
- `PCPhoneRemote-v2.5.0.ipa`: Native iOS (`arm64`) unsigned IPA with QR scanner, WidgetKit & Siri Shortcuts (sideload via Sideloadly / AltStore / TrollStore).
- `apps.json`: AltStore / SideStore source feed.
- `PCPhoneRemote-Setup.exe`: Windows installer & animated desktop control center launcher.
- `PCPhoneRemote-Linux-Installer.run`: per-user Linux installer.
- `PCPhoneRemote-Windows-v2.5.0.zip`: portable Windows package and native x64 sign-in binaries.
- `PCPhoneRemote-Relay-v2.5.0.zip`: self-hosted Relay v2 sources.
- `PCPhoneRemote-iOS-Source-v2.5.0.zip`: SwiftUI sources for local Xcode signing/building (includes watchOS companion target).
- `SHA256SUMS.txt`: download checksums.

Container: `ghcr.io/kznkutsubyo/remote-pc-control-relay:2.5.0`.
