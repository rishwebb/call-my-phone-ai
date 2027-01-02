import http from "node:http";
import https from "node:https";
import os from "node:os";
import { WebSocket, WebSocketServer } from "ws";
import { verifyToken, type AuthState } from "./auth.js";
import type { CallManager } from "./call-manager.js";
import type { BridgeConfig } from "./config.js";
import { AuthHelloSchema, makeMessage, WireEnvelopeSchema, type WireEnvelope } from "./protocol.js";

export interface SignalingServer {
  close(): Promise<void>;
  getConnectedDevice(): string | null;
}

export function startSignalingServer(
  config: BridgeConfig,
  auth: AuthState,
  calls: CallManager,
): Promise<SignalingServer> {
  return new Promise((resolve) => {
    const server =
      config.useTls && auth.tlsCertPem && auth.tlsKeyPem
        ? https.createServer({ cert: auth.tlsCertPem, key: auth.tlsKeyPem })
        : http.createServer();

    const wss = new WebSocketServer({
      server,
      path: "/ws",
      maxPayload: 64 * 1024, // 64 KB hard cap against memory exhaustion DoS
    });
    let phoneSocket: WebSocket | null = null;
    let phoneDeviceName: string | null = null;
    let isAlive = false;

    // Simple per-IP connection & auth-failure rate limiting
    const MAX_AUTH_FAILURES_PER_MIN = 10;
    const MAX_PENDING_PER_IP = 5;
    const authFailures = new Map<string, { count: number; resetAt: number }>();
    const pendingByIp = new Map<string, number>();

    const isRateLimited = (ip: string): boolean => {
      const entry = authFailures.get(ip);
      if (!entry) return false;
      if (Date.now() > entry.resetAt) {
        authFailures.delete(ip);
        return false;
      }
      return entry.count >= MAX_AUTH_FAILURES_PER_MIN;
    };

    const recordAuthFailure = (ip: string): void => {
      const now = Date.now();
      const entry = authFailures.get(ip);
      if (!entry || now > entry.resetAt) {
        authFailures.set(ip, { count: 1, resetAt: now + 60_000 });
      } else {
        entry.count += 1;
      }
    };

    const sendToPhone = (msg: WireEnvelope<Record<string, unknown>>): boolean => {
      if (!phoneSocket || phoneSocket.readyState !== WebSocket.OPEN) return false;
      phoneSocket.send(JSON.stringify(msg));
      return true;
    };

    calls.attachSignaling(sendToPhone, () => phoneSocket !== null && phoneSocket.readyState === WebSocket.OPEN);

    const heartbeat = setInterval(() => {
      if (!phoneSocket) return;
      if (!isAlive) {
        console.warn("[ws] Phone heartbeat missed — closing socket");
        phoneSocket.terminate();
        return;
      }
      isAlive = false;
      phoneSocket.ping();
    }, 15_000);

    wss.on("connection", (ws, req) => {
      let authed = false;
      const remoteIp = req.socket.remoteAddress ?? "unknown";

      if (isRateLimited(remoteIp)) {
        console.warn(`[ws] Rate-limited connection from ${remoteIp}`);
        ws.close(4008, "rate_limited");
        return;
      }

      const pendingCount = (pendingByIp.get(remoteIp) ?? 0) + 1;
      if (pendingCount > MAX_PENDING_PER_IP) {
        ws.close(4008, "too_many_pending_connections");
        return;
      }
      pendingByIp.set(remoteIp, pendingCount);

      const decrementPending = () => {
        const cur = pendingByIp.get(remoteIp) ?? 0;
        if (cur <= 1) pendingByIp.delete(remoteIp);
        else pendingByIp.set(remoteIp, cur - 1);
      };

      const authTimer = setTimeout(() => {
        if (!authed) {
          recordAuthFailure(remoteIp);
          ws.close(4001, "auth_timeout");
        }
      }, 6000);

      ws.on("pong", () => {
        if (ws === phoneSocket) isAlive = true;
      });

      ws.on("message", (raw) => {
        let parsed: WireEnvelope<Record<string, unknown>>;
        try {
          const json = JSON.parse(raw.toString("utf8"));
          parsed = WireEnvelopeSchema.parse(json) as WireEnvelope<Record<string, unknown>>;
        } catch (err) {
          console.warn(`[ws] Dropped invalid message from ${remoteIp}:`, (err as Error).message);
          return;
        }

        if (!authed) {
          if (parsed.type !== "auth.hello") {
            ws.close(4001, "expected_auth_hello");
            return;
          }
          const hello = AuthHelloSchema.safeParse(parsed.payload);
          if (!hello.success || !verifyToken(auth.token, hello.data.token)) {
            recordAuthFailure(remoteIp);
            console.warn(`[ws] Rejected unauthenticated connection from ${remoteIp}`);
            ws.close(4001, "invalid_token");
            return;
          }

          clearTimeout(authTimer);
          decrementPending();
          authed = true;

          // Replace stale previous phone connection cleanly
          if (phoneSocket && phoneSocket !== ws && phoneSocket.readyState === WebSocket.OPEN) {
            phoneSocket.close(4000, "replaced_by_new_session");
          }
          phoneSocket = ws;
          phoneDeviceName = hello.data.deviceName;
          isAlive = true;
          console.log(`[ws] Phone connected: ${phoneDeviceName} (${remoteIp})`);

          ws.send(
            JSON.stringify(
              makeMessage("auth.ok", {
                serverName: os.hostname(),
                defaultCallerName: config.defaultCallerName,
                voiceProvider: config.voiceProvider,
                activeCallId: calls.getActiveCallId(),
              }),
            ),
          );
          return;
        }

        isAlive = true;
        if (parsed.type === "ping") {
          ws.send(JSON.stringify(makeMessage("pong", { seq: parsed.payload.seq ?? 0 })));
          return;
        }

        void calls.handlePhoneMessage(parsed);
      });

      ws.on("close", () => {
        clearTimeout(authTimer);
        if (!authed) decrementPending();
        if (ws === phoneSocket) {
          console.log(`[ws] Phone disconnected: ${phoneDeviceName ?? remoteIp}`);
          phoneSocket = null;
          phoneDeviceName = null;
          void calls.handlePhoneDisconnected();
        }
      });

      ws.on("error", () => {
        // handled by close
      });
    });

    server.listen(config.signalingPort, "0.0.0.0", () => {
      resolve({
        getConnectedDevice: () => phoneDeviceName,
        close: () =>
          new Promise((res) => {
            clearInterval(heartbeat);
            wss.close(() => server.close(() => res()));
          }),
      });
    });
  });
}
