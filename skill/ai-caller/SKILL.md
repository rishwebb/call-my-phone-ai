---
name: ai-caller
description: Call the user's Android phone over Wi-Fi/LAN with low-latency AI voice when a long coding task finishes or needs a spoken decision. Handles checking bridge health, triggering incoming calls with a custom caller name (e.g. Jarvis), and reading back the user's spoken reply and transcript.
---

# AI Caller Skill

Use this skill whenever the user asks you to **call their phone** after finishing work, or when a long task completes / hits a blocker and the user wants a live voice call instead of a text ping.

## Prerequisites Check

Check whether the local AI Caller bridge is running:

```powershell
Invoke-RestMethod http://127.0.0.1:8788/health
```

Expected JSON:
- `ok`: `true`
- `phoneConnected`: `true` (if `false`, tell the user to open the **AI Caller** app on their Android phone so it connects to the bridge).

If the bridge is **not** running, start it from the repository root (`bridge/`):

```powershell
cd bridge
npm run dev
```

On first run, tell the user to scan the pairing QR code printed in the terminal using the Android app's **Pair** screen.

## Triggering a Call

Send a call request to the loopback-only trigger API (`http://127.0.0.1:8788/call`) or run the CLI helper:

```powershell
# Using the CLI (from bridge/)
npm run call -- --caller "Jarvis" --title "Dentist website ready" --summary "I built the dentist clinic landing page with booking form and services section. Want me to deploy or change the colors?" --wait
```

Or via HTTP (PowerShell):

```powershell
$body = @{
  callerName = "Jarvis"
  title      = "Task complete"
  summary    = "Brief plain-English summary of what you finished."
  question   = "Optional question for the user."
  wait       = $true
  waitTimeoutSec = 120
} | ConvertTo-Json

Invoke-RestMethod -Uri http://127.0.0.1:8788/call -Method Post -ContentType "application/json" -Body $body
```

## Reading the Call Outcome

When `wait = $true`, the response includes:
- `state`: `"ENDED"` | `"DECLINED"` | `"MISSED"` | `"CANCELLED"` | `"FAILED_OFFLINE"`
- `decision`: Brief decision parsed from the call (if the AI finalized one)
- `userReply`: Last spoken reply from the user
- `transcript`: Full timestamped conversation array (`speaker`, `text`)

Use `decision` / `userReply` immediately to continue the user's task.

## Cancelling a Ringing or Active Call

```powershell
Invoke-RestMethod -Uri http://127.0.0.1:8788/cancel -Method Post -ContentType "application/json" -Body "{}"
```

## Safety Rules
- Never read secrets, API keys, or passwords aloud in `summary` or `question`.
- Keep `summary` concise (1–3 sentences) so the voice call starts naturally.
- Only trigger a call when the user asked to be called or enabled calling for the task.
