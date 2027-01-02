# Security Policy

## Supported Versions

| Version | Supported |
| --- | --- |
| `main` / latest release (`v1.0.x`) | Yes |
| Older snapshots | No |

## Reporting a Vulnerability

If you discover a security vulnerability in **Call My Phone AI**, please report it responsibly:

- Open a **private security advisory** on GitHub (`Security -> Advisories -> Report a vulnerability`) if available on the repository.
- Otherwise, open an issue describing the impact without publishing live tokens, private keys, or exploit payloads targeting third-party hosts.

Please include:
- Affected component (`bridge/`, `audio-worker/`, `android/`, or `skill/`)
- Steps to reproduce or a minimal proof of concept
- Expected vs. actual behavior and suggested mitigation if known

## Threat Model

Call My Phone AI runs on a **trusted home or local Wi-Fi network** with three components:
1. **`bridge/`** - Node.js/TypeScript signaling hub (`wss://` on port `8787` with SHA-256 certificate pinning + 256-bit bearer token) and loopback control dashboard (`http://127.0.0.1:8788`).
2. **`audio-worker/`** - Local Python STT/TTS service (`ws://127.0.0.1:8790`) using `faster-whisper` and `Kokoro-82M`.
3. **`android/`** - Native Kotlin + Compose ringing client (`arm64-v8a`) that connects directly to `bridge/` over LAN Wi-Fi.

The primary threat boundaries are:
- Untrusted web pages in the user's browser attempting DNS rebinding, CSRF, or Cross-Site WebSocket Hijacking (CSWSH) against `127.0.0.1:8788` or `127.0.0.1:8790`.
- Untrusted local apps or links on Android sending forged `aicaller://pair` deep links.
- Untrusted devices on the same LAN attempting unauthenticated signaling, oversized payloads, or cleartext interception.
- Prompt injection via spoken audio when connected to a tool-capable coding agent CLI.

## Security Hardening Controls

### Bridge (`bridge/`)
- **Stored XSS Prevention**: `escapeHtml()` escapes all server-side interpolations in the loopback dashboard HTML (`<`, `>`, `&`, `"`, `'`). Dashboard JavaScript is served separately from `GET /dashboard.js` using `createElement` and `textContent` rather than `innerHTML`.
- **Strict HTTP Headers & CSP**: Loopback responses enforce `Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`, and `Cross-Origin-Resource-Policy: same-origin`.
- **DNS Rebinding & CSRF Protection**: Requests are validated against allowed loopback `Host` headers, allowed `Origin` headers, and `Sec-Fetch-Site`. Browser-originated `POST /call` and `POST /cancel` require `Content-Type: application/json` and a per-session `X-Bridge-Csrf` token.
- **Payload Caps & Timeouts**: JSON request bodies are capped at `64 KB` (`413 payload_too_large`), WebSocket frames are capped at `64 KB`, HTTP `requestTimeout` is `15s`, and `headersTimeout` is `10s`.
- **WebSocket Rate Limiting**: Signaling server limits auth failures (`10/min` per IP) and pending unauthenticated connections (`5` per IP), closing abusive sockets with code `4008`.
- **Data Protection & Retention**: `data/auth.json` and persisted call transcripts (`data/calls/*.json`) are written with mode `0o600`. The in-memory `calls` map is capped at `100` entries (evicting oldest terminal records). Transcript persistence can be disabled by setting `SAVE_TRANSCRIPTS=false`.

### Audio Worker (`audio-worker/`)
- **CSWSH Mitigation**: Rejects WebSocket upgrades containing a browser `Origin` header.
- **Optional Bearer Auth**: Supports `AUDIO_WORKER_TOKEN` validated with `hmac.compare_digest`.
- **Backpressure & DoS Guards**: Caps WebSocket `max_size` at `512 KB`, bounds `tts_queue` (`maxsize=12`, dropping gracefully when full), and limits concurrent STT tasks with `asyncio.Semaphore(2)`.

### Android Client (`android/`)
- **Cleartext Traffic Disabled**: `android:usesCleartextTraffic="false"` in `AndroidManifest.xml`, and `SignalingClient.connect()` rejects non-TLS `ws://` URLs by default (`insecure_ws_rejected`).
- **Deep-Link Confirmation**: `aicaller://pair` links never silently overwrite existing pairing state. The app presents an explicit confirmation modal showing the full `url`, `callerName`, and TLS SHA-256 pin status, and blocks non-`wss://` links.
- **Caller Identity Disclosure**: The incoming call screen displays an unremovable `AI CALL` badge above `callerName` so spoofed caller names cannot impersonate native cellular calls over the lock screen.
- **Safe Malformed Envelope Logging**: Dropped malformed signaling envelopes are logged with truncated previews and rate-limited (`5/min`).
- **Release Signing Hygiene**: No keystore passwords are hardcoded in `build.gradle.kts`; signed release builds require `AICALLER_STORE_PASS` and `AICALLER_KEY_PASS` environment variables.

## Known Residual Risks

- **Indirect Prompt Injection (`agy-hybrid` provider)**: When configured to use a full-tool CLI coding agent (`agy-hybrid`), transcribed speech can influence the agent's tool execution. If you want conversational voice without filesystem/shell tool access, use a tool-less `openai-compat` provider instead.
- **QR Pairing Token Visibility**: The loopback dashboard displays the pairing QR code containing the permanent bearer token for convenience during local pairing. Keep the dashboard screen private during screen sharing or recording, and rotate `data/auth.json` if a QR code is ever exposed publicly.
- **`CAMERA` Permission**: Requested solely for scanning the local pairing QR code inside the app. No camera frames are streamed or persisted.
