import crypto from "node:crypto";
import http from "node:http";
import QRCode from "qrcode";
import type { AuthState } from "./auth.js";
import { buildPairingPayload } from "./auth.js";
import type { CallManager } from "./call-manager.js";
import type { BridgeConfig } from "./config.js";
import { TriggerCallRequestSchema } from "./protocol.js";
import type { SignalingServer } from "./signaling-ws.js";

const MAX_BODY_BYTES = 64 * 1024; // 64 KB hard cap against memory exhaustion DoS

export function escapeHtml(raw: string): string {
  return raw
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function isAllowedHostHeader(hostHeader: string | undefined, port: number): boolean {
  if (!hostHeader) return false;
  const h = hostHeader.trim().toLowerCase();
  return h === `127.0.0.1:${port}` || h === `localhost:${port}` || h === `[::1]:${port}`;
}

function isAllowedOrigin(originHeader: string | undefined, port: number): boolean {
  // Missing Origin is normal for local CLI, PowerShell, curl, and agent hooks.
  if (!originHeader) return true;
  const o = originHeader.trim().toLowerCase();
  return o === `http://127.0.0.1:${port}` || o === `http://localhost:${port}` || o === `http://[::1]:${port}`;
}

function setSecurityHeaders(res: http.ServerResponse): void {
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("X-Frame-Options", "DENY");
  res.setHeader("Referrer-Policy", "no-referrer");
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("Cross-Origin-Resource-Policy", "same-origin");
}

function sendJson(res: http.ServerResponse, status: number, body: unknown): void {
  setSecurityHeaders(res);
  const payload = JSON.stringify(body, null, 2);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(payload),
  });
  res.end(payload);
}

async function readJsonBody(req: http.IncomingMessage): Promise<unknown> {
  const chunks: Buffer[] = [];
  let totalBytes = 0;

  for await (const chunk of req) {
    const buf = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk);
    totalBytes += buf.byteLength;
    if (totalBytes > MAX_BODY_BYTES) {
      const err = new Error("payload_too_large") as Error & { statusCode?: number };
      err.statusCode = 413;
      throw err;
    }
    chunks.push(buf);
  }

  const raw = Buffer.concat(chunks).toString("utf8").trim();
  if (!raw) return {};
  return JSON.parse(raw);
}

function hasJsonContentType(req: http.IncomingMessage): boolean {
  const ct = (req.headers["content-type"] ?? "").toLowerCase();
  return ct.startsWith("application/json");
}

function isCrossSiteFetch(req: http.IncomingMessage): boolean {
  const site = (req.headers["sec-fetch-site"] ?? "").toLowerCase();
  return site === "cross-site";
}

function buildDashboardHtml(qrSvg: string, pairingJson: string, config: BridgeConfig, csrfToken: string): string {
  const safePairing = escapeHtml(pairingJson);
  const safeProvider = escapeHtml(config.voiceProvider);
  const safeHostIp = escapeHtml(config.hostIp);
  const safeCaller = escapeHtml(config.defaultCallerName);
  const safeCsrf = escapeHtml(csrfToken);

  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <meta name="csrf-token" content="${safeCsrf}" />
  <title>AI Caller — Control Panel</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    body {
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      background: radial-gradient(circle at top, #0f1b38 0%, #060913 60%);
      color: #f1f5f9;
      min-height: 100vh;
      padding: 32px 20px;
    }
    .wrap { max-width: 960px; margin: 0 auto; display: grid; gap: 20px; }
    header { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px; }
    h1 { font-size: 28px; letter-spacing: -0.5px; }
    .pill {
      display: inline-flex; align-items: center; gap: 8px;
      background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.1);
      padding: 8px 14px; border-radius: 999px; font-size: 13px; font-weight: 600;
    }
    .dot { width: 10px; height: 10px; border-radius: 50%; background: #64748b; }
    .dot.ok { background: #10b981; box-shadow: 0 0 12px #10b981; }
    .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(300px, 1fr)); gap: 20px; }
    .card {
      background: rgba(16, 23, 42, 0.85); border: 1px solid rgba(255,255,255,0.08);
      border-radius: 20px; padding: 22px; display: flex; flex-direction: column; gap: 14px;
    }
    .card h2 { font-size: 15px; color: #94a3b8; text-transform: uppercase; letter-spacing: 1px; }
    .qr-box {
      background: #ffffff; padding: 14px; border-radius: 16px;
      width: fit-content; margin: 0 auto; box-shadow: 0 10px 30px rgba(0,0,0,0.4);
    }
    .qr-box svg { display: block; width: 220px; height: 220px; }
    input, textarea {
      width: 100%; background: #080d1a; color: #f8fafc;
      border: 1px solid rgba(255,255,255,0.12); border-radius: 12px;
      padding: 10px 12px; font-size: 14px; font-family: inherit;
    }
    textarea { min-height: 76px; resize: vertical; }
    .row { display: flex; gap: 10px; }
    button {
      border: 0; border-radius: 12px; padding: 12px 16px; font-weight: 700;
      cursor: pointer; font-size: 14px; transition: transform 0.1s, opacity 0.15s;
    }
    button:active { transform: scale(0.98); }
    .btn-primary { background: #10b981; color: #04100b; flex: 1; }
    .btn-danger { background: #ef4444; color: #fff; }
    .btn-ghost { background: rgba(255,255,255,0.08); color: #e2e8f0; }
    pre {
      background: #080d1a; padding: 10px 12px; border-radius: 10px;
      font-size: 11px; color: #94a3b8; overflow-x: auto; max-height: 90px;
    }
    .transcript { display: flex; flex-direction: column; gap: 8px; max-height: 220px; overflow-y: auto; }
    .line { padding: 9px 12px; border-radius: 12px; font-size: 13px; line-height: 1.4; }
    .line.ai { background: rgba(34,211,238,0.12); border-left: 3px solid #22d3ee; }
    .line.user { background: rgba(16,185,129,0.12); border-left: 3px solid #10b981; }
    .muted { font-size: 12px; color: #64748b; }
  </style>
</head>
<body>
  <div class="wrap">
    <header>
      <div>
        <h1>AI Caller</h1>
        <div class="muted">Local Dashboard • ${safeProvider} • ${safeHostIp}:${config.signalingPort}</div>
      </div>
      <div class="pill"><span id="dot" class="dot"></span><span id="statusText">Checking...</span></div>
    </header>

    <div class="grid">
      <div class="card">
        <h2>Scan to Pair Phone</h2>
        <div class="qr-box">${qrSvg}</div>
        <button id="copyBtn" class="btn-ghost" type="button">Copy Pairing JSON</button>
        <pre id="pairJson">${safePairing}</pre>
      </div>

      <div class="card">
        <h2>Trigger Call</h2>
        <input id="callerName" value="${safeCaller}" placeholder="Caller Name (e.g. Jarvis)" />
        <input id="title" value="Sir, your AI is calling you" placeholder="Call subtitle" />
        <textarea id="summary" placeholder="What should your AI say?">Your task finished and all tests passed. Ask if they want any changes.</textarea>
        <div class="row">
          <button id="callBtn" class="btn-primary" type="button">Call Phone Now</button>
          <button id="cancelBtn" class="btn-danger" type="button">Cancel</button>
        </div>
        <div id="callFeedback" class="muted"></div>
        <h2>Latest Call Transcript</h2>
        <div id="transcript" class="transcript"><div class="muted">No calls yet.</div></div>
      </div>
    </div>
  </div>
  <script src="/dashboard.js"></script>
</body>
</html>`;
}

const DASHBOARD_JS = `(() => {
  const csrfMeta = document.querySelector('meta[name="csrf-token"]');
  const csrfToken = csrfMeta ? csrfMeta.getAttribute('content') || '' : '';

  function renderTranscript(latest) {
    const box = document.getElementById('transcript');
    if (!box) return;
    box.textContent = '';
    if (!latest || !Array.isArray(latest.transcript) || latest.transcript.length === 0) {
      const empty = document.createElement('div');
      empty.className = 'muted';
      empty.textContent = 'No calls yet.';
      box.appendChild(empty);
      return;
    }
    for (const line of latest.transcript) {
      const div = document.createElement('div');
      const roleClass = line.speaker === 'ai' ? 'ai' : 'user';
      div.className = 'line ' + roleClass;
      const label = document.createElement('b');
      label.textContent = (line.speaker === 'ai' ? String(latest.callerName || 'AI') : 'You') + ': ';
      const text = document.createTextNode(String(line.text || ''));
      div.appendChild(label);
      div.appendChild(text);
      box.appendChild(div);
    }
  }

  async function refresh() {
    try {
      const h = await fetch('/health', { credentials: 'same-origin' }).then((r) => r.json());
      const dot = document.getElementById('dot');
      const txt = document.getElementById('statusText');
      if (dot && txt) {
        if (h.phoneConnected) {
          dot.classList.add('ok');
          txt.textContent = 'Connected: ' + (h.deviceName || 'Phone') + (h.activeCallId ? ' • In Call' : '');
        } else {
          dot.classList.remove('ok');
          txt.textContent = 'Waiting for phone...';
        }
      }
      const c = await fetch('/calls', { credentials: 'same-origin' }).then((r) => r.json());
      const latest = (c.calls || [])[0];
      renderTranscript(latest);
    } catch {}
  }

  async function triggerCall() {
    const fb = document.getElementById('callFeedback');
    if (fb) fb.textContent = 'Ringing...';
    const body = {
      callerName: document.getElementById('callerName').value || 'Jarvis',
      title: document.getElementById('title').value || 'AI Task Update',
      summary: document.getElementById('summary').value || 'Say hello briefly.',
      urgency: 'high',
      wait: false,
    };
    const res = await fetch('/call', {
      method: 'POST',
      credentials: 'same-origin',
      headers: {
        'Content-Type': 'application/json',
        'X-Bridge-Csrf': csrfToken,
      },
      body: JSON.stringify(body),
    });
    const data = await res.json();
    if (fb) fb.textContent = res.ok ? ('Call ' + data.state + ' (' + data.callId + ')') : ('Error: ' + data.error);
    refresh();
  }

  async function cancelCall() {
    await fetch('/cancel', {
      method: 'POST',
      credentials: 'same-origin',
      headers: {
        'Content-Type': 'application/json',
        'X-Bridge-Csrf': csrfToken,
      },
      body: '{}',
    });
    const fb = document.getElementById('callFeedback');
    if (fb) fb.textContent = 'Cancelled.';
    refresh();
  }

  function copyPair() {
    const el = document.getElementById('pairJson');
    if (el && navigator.clipboard) {
      navigator.clipboard.writeText(el.textContent || '');
    }
    const fb = document.getElementById('callFeedback');
    if (fb) fb.textContent = 'Pairing JSON copied!';
  }

  document.getElementById('callBtn')?.addEventListener('click', triggerCall);
  document.getElementById('cancelBtn')?.addEventListener('click', cancelCall);
  document.getElementById('copyBtn')?.addEventListener('click', copyPair);

  refresh();
  setInterval(refresh, 2000);
})();`;

/**
 * Loopback-ONLY HTTP API + Web Dashboard (http://127.0.0.1:8788/).
 * Hardened against XSS, DNS rebinding, CSRF, cross-site reads, and oversized payloads.
 */
export function startLoopbackApi(
  config: BridgeConfig,
  auth: AuthState,
  calls: CallManager,
  signaling: SignalingServer,
): Promise<http.Server> {
  const csrfToken = crypto.randomBytes(24).toString("hex");

  return new Promise((resolve) => {
    const server = http.createServer(async (req, res) => {
      // 1. Defend against DNS rebinding attacks
      if (!isAllowedHostHeader(req.headers.host, config.loopbackApiPort)) {
        sendJson(res, 403, { error: "forbidden_host" });
        return;
      }

      // 2. Reject cross-site browser requests (CSRF & silent /pair exfiltration)
      if (isCrossSiteFetch(req) || !isAllowedOrigin(req.headers.origin, config.loopbackApiPort)) {
        sendJson(res, 403, { error: "forbidden_origin" });
        return;
      }

      const url = new URL(req.url ?? "/", `http://127.0.0.1:${config.loopbackApiPort}`);

      try {
        if (req.method === "GET" && (url.pathname === "/" || url.pathname === "/dashboard")) {
          const pairingJson = buildPairingPayload({
            useTls: config.useTls,
            hostIp: config.hostIp,
            port: config.signalingPort,
            auth,
            defaultCallerName: config.defaultCallerName,
          });
          const qrSvg = await QRCode.toString(pairingJson, { type: "svg", margin: 1 });
          const html = buildDashboardHtml(qrSvg, pairingJson, config, csrfToken);
          setSecurityHeaders(res);
          res.setHeader(
            "Content-Security-Policy",
            "default-src 'self'; img-src 'self' data:; style-src 'unsafe-inline'; script-src 'self'; frame-ancestors 'none'; base-uri 'none'",
          );
          res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
          res.end(html);
          return;
        }

        if (req.method === "GET" && url.pathname === "/dashboard.js") {
          setSecurityHeaders(res);
          res.writeHead(200, { "Content-Type": "application/javascript; charset=utf-8" });
          res.end(DASHBOARD_JS);
          return;
        }

        if (req.method === "GET" && url.pathname === "/health") {
          sendJson(res, 200, {
            ok: true,
            phoneConnected: calls.isPhoneConnected(),
            deviceName: signaling.getConnectedDevice(),
            activeCallId: calls.getActiveCallId(),
            voiceProvider: config.voiceProvider,
            defaultCallerName: config.defaultCallerName,
            signalingUrl: `${config.useTls ? "wss" : "ws"}://${config.hostIp}:${config.signalingPort}/ws`,
          });
          return;
        }

        if (req.method === "GET" && url.pathname === "/pair") {
          sendJson(res, 200, {
            pairing: JSON.parse(
              buildPairingPayload({
                useTls: config.useTls,
                hostIp: config.hostIp,
                port: config.signalingPort,
                auth,
                defaultCallerName: config.defaultCallerName,
              }),
            ),
          });
          return;
        }

        if (req.method === "POST" && (url.pathname === "/call" || url.pathname === "/cancel")) {
          if (!hasJsonContentType(req)) {
            sendJson(res, 415, { error: "expected_application_json" });
            return;
          }
          // Browser requests MUST present matching CSRF token (CLI/hooks omit Origin)
          if (req.headers.origin) {
            const providedCsrf = String(req.headers["x-bridge-csrf"] ?? "");
            const a = Buffer.from(csrfToken, "utf8");
            const b = Buffer.from(providedCsrf, "utf8");
            if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) {
              sendJson(res, 403, { error: "invalid_csrf_token" });
              return;
            }
          }
        }

        if (req.method === "POST" && url.pathname === "/call") {
          const body = await readJsonBody(req);
          const parsed = TriggerCallRequestSchema.safeParse(body);
          if (!parsed.success) {
            sendJson(res, 400, { error: "invalid_request", details: parsed.error.flatten() });
            return;
          }
          const rec = await calls.triggerCall(parsed.data);
          sendJson(res, 200, rec);
          return;
        }

        if (req.method === "GET" && url.pathname === "/calls") {
          sendJson(res, 200, { calls: calls.listCalls() });
          return;
        }

        const callMatch = url.pathname.match(/^\/calls\/([a-f0-9]+)$/i);
        if (req.method === "GET" && callMatch) {
          const rec = calls.getCall(callMatch[1]);
          if (!rec) {
            sendJson(res, 404, { error: "call_not_found" });
            return;
          }
          sendJson(res, 200, rec);
          return;
        }

        if (req.method === "POST" && url.pathname === "/cancel") {
          const body = (await readJsonBody(req)) as { callId?: string; reason?: string };
          const rec = await calls.cancelCall(body.callId, body.reason);
          sendJson(res, 200, { cancelled: rec !== null, call: rec });
          return;
        }

        sendJson(res, 404, { error: "not_found" });
      } catch (err) {
        const statusCode = (err as { statusCode?: number }).statusCode ?? 409;
        sendJson(res, statusCode, { error: (err as Error).message });
      }
    });

    server.requestTimeout = 15_000;
    server.headersTimeout = 10_000;
    server.listen(config.loopbackApiPort, "127.0.0.1", () => resolve(server));
  });
}
