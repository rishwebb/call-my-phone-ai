---
name: call-my-phone-ai
description: Turn any AI coding agent into a live phone caller that rings the user's Android phone over local Wi-Fi using WebRTC, Kokoro-82M voice, Whisper CUDA STT, and Antigravity CLI. Use when the user asks to be called on their phone when a task finishes or needs a spoken decision. Handles prerequisite checks, installation, starting the bridge/audio-worker, pairing via the localhost QR dashboard, triggering calls with custom caller names, reading back spoken replies/decisions, and cleanly cancelling calls.
---

# Call My Phone AI — Agent Skill

Let any AI coding agent **call the user's Android phone over local Wi-Fi** — zero phone numbers, zero Twilio billing, direct peer-to-peer WebRTC audio, and a frosted iOS-style call screen.

## 1. Check If Already Running

```powershell
Invoke-RestMethod http://127.0.0.1:8788/health
```

- `ok: true` and `phoneConnected: true` → Jump straight to **Section 4 (Trigger a Call)**.
- `phoneConnected: false` → Tell the user to open **Call My Phone AI** on their Android phone (on the same Wi-Fi network) and tap **Connect** (or scan the QR at `http://127.0.0.1:8788/`).
- Connection refused → Continue to **Section 2 (Install & Start)**.

## 2. First-Time Install (If Needed)

If the repo isn't present locally yet:

```powershell
git clone https://github.com/rishwebb/call-my-phone-ai.git
cd call-my-phone-ai
Copy-Item .env.example .env
```

Windows Firewall (run once in Administrator PowerShell — scoped strictly to `LocalSubnet`):

```powershell
.\scripts\setup-firewall.ps1
```

Build the laptop bridge:

```powershell
cd bridge
npm install
npm run build
```

*(Optional for AI voice mode instead of loopback echo test)*:
1. Install & sign in to Antigravity CLI: `irm https://antigravity.google/cli/install.ps1 | iex` and `agy login`.
2. Run `.\audio-worker\setup.ps1` (creates an isolated Python 3.11 `.venv` without touching global `PATH`).
3. Download `kokoro-v1.0.onnx` and `voices-v1.0.bin` into `audio-worker/models/` (from `thewh1teagle/kokoro-onnx` releases).
4. Set `VOICE_PROVIDER=agy-hybrid` in `.env` and start `audio-worker/.venv/Scripts/python.exe audio-worker/server.py`.

## 3. Start the Bridge & Pair Phone

Start the bridge in the background (serves the **QR Control Panel** at `http://127.0.0.1:8788/`):

```powershell
cd bridge
npm run dev
```

Tell the user to open **`http://127.0.0.1:8788/`** and scan the QR code inside the Android app's **Pair** tab.

## 4. Trigger a Call (Dynamic Caller Name & Context)

Call `POST http://127.0.0.1:8788/call` with any custom `callerName`, `title`, and `summary` (no app rebuild needed!):

```powershell
$body = @{
  callerName     = "Jarvis"
  title          = "Build complete"
  summary        = "I finished building the requested feature and all tests passed. Ask if they want any changes or are ready to deploy."
  question       = "Should I deploy it now?"
  urgency        = "high"
  wait           = $true
  waitTimeoutSec = 120
} | ConvertTo-Json

Invoke-RestMethod -Uri "http://127.0.0.1:8788/call" -Method Post -ContentType "application/json" -Body $body
```

Or via CLI from `bridge/`:

```powershell
npm run call -- --caller "Jarvis" --title "Build complete" --summary "All tests passed. Ready to deploy?" --wait
```

## 5. Interpret the Call Outcome

The JSON response contains:
- `state`: `"ENDED"` | `"DECLINED"` | `"MISSED"` | `"CANCELLED"` | `"FAILED_OFFLINE"`
- `decision`: Concise spoken decision parsed from the call (if resolved)
- `userReply`: Last spoken reply (or quick-decline message like `"Busy right now — please send a text summary."`)
- `transcript`: Full array of `{ speaker, text, final, ts }`

Act immediately on `decision` / `userReply` to continue the user's task.

## 6. Inspect or Cancel Calls

```powershell
# Poll a call by ID
Invoke-RestMethod http://127.0.0.1:8788/calls/<callId>

# Cancel ringing or active call
Invoke-RestMethod -Uri http://127.0.0.1:8788/cancel -Method Post -ContentType "application/json" -Body "{}"
```

## 7. Safety & Etiquette Rules
- Never read secrets, API keys, tokens, or passwords aloud in `summary` or `question`.
- Keep `summary` crisp (1–3 sentences) so the call opens naturally.
- Only trigger a call when the user asked to be called or opted into voice notifications for the task.
- Always leave `audio-worker` and `bridge` bound to `127.0.0.1` for control APIs (`8788` / `8790`).
