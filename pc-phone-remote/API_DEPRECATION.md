# Legacy HTTP Route Deprecation Plan (v2.4 → v3.0)

The following v1 HTTP routes remain active in `v2.x` for backward compatibility with early clients, and emit standard RFC 8594 / RFC 9745 deprecation headers:

- `Deprecation: true`
- `Sunset: Wed, 31 Dec 2026 23:59:59 GMT`
- `Link: </api/v2>; rel="successor-version"`

| Legacy Route | Successor | Scheduled Removal |
| --- | --- | --- |
| `GET /pair` | `GET /desktop` (`http://127.0.0.1:8765/desktop`, QR Pairing & Paired Devices tab) | `v3.0.0` |
| `GET /share` | `GET /app` (Full Mobile PWA Exchange tab) + `POST /api/files/upload` & `GET /api/files/download` | `v3.0.0` |
| `POST /api/command` | `POST /api/v2` (`{"action": "command", "command": "<mute|lock|sleep|restart|shutdown>"}`) | `v3.0.0` |

## Migration Notes for Custom Integrations
1. Authenticate once with `POST /login` (`pin=<PIN>&device_id=<uuid>&device_name=<label>&platform=<os>`) to obtain a revocable per-device token in `X-Device-Token`.
2. Send `Authorization: Bearer <X-Device-Token>` to `POST /api/v2`, `GET /api/screen.mjpg`, `POST /api/files/upload`, and `GET /api/files/download`.
