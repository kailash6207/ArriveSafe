import { createHash, randomBytes, timingSafeEqual } from "node:crypto";
import { readFileSync } from "node:fs";
import { createServer } from "node:https";
import { pathToFileURL } from "node:url";
import bcrypt from "bcryptjs";
import { WebSocket, WebSocketServer } from "ws";
import { setupFrame, validateClientFrame, validateToolCall } from "./live-protocol.mjs";

const SESSION_MS = 15 * 60_000;
const LIVE_MS = 4 * 60_000;
const MAX_BUFFER_BYTES = 512 * 1024;
const digest = (value) => createHash("sha256").update(value).digest();
const tokenKey = (value) => digest(value).toString("hex");
const json = (response, code, data) => {
  response.writeHead(code, {
    "Content-Type": "application/json",
    "Cache-Control": "no-store",
    "Strict-Transport-Security": "max-age=31536000",
    "X-Content-Type-Options": "nosniff",
  });
  response.end(data === undefined ? "" : JSON.stringify(data));
};

function takeAttempt(attempts, key, limit, now = Date.now()) {
  const times = (attempts.get(key) ?? []).filter((time) => time > now - 60_000);
  if (times.length >= limit) return false;
  attempts.set(key, [...times, now]);
  return true;
}

async function jsonBody(request, maxBytes) {
  if (request.headers["content-type"]?.split(";")[0] !== "application/json") return null;
  const chunks = [];
  let length = 0;
  for await (const chunk of request.iterator({ destroyOnReturn: false })) {
    length += chunk.length;
    if (length > maxBytes) {
      request.resume();
      return null;
    }
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks));
  } catch {
    // Invalid request body.
  }
  return null;
}

async function credentials(request) {
  const { username, password } = await jsonBody(request, 2048) ?? {};
  if (typeof username === "string" && username.length > 0 && username.length <= 128 &&
      typeof password === "string" && Buffer.byteLength(password) > 0 &&
      Buffer.byteLength(password) <= 72 && !password.includes("\0")) return { username, password };
  return null;
}

export function validChatHistory(messages) {
  return Array.isArray(messages) && messages.length >= 1 && messages.length <= 12 &&
    messages.every((message) => message && Object.keys(message).length === 2 &&
      (message.role === "user" || message.role === "model") &&
      typeof message.text === "string" && message.text.trim().length > 0 && message.text.length <= 1000) &&
    messages.at(-1).role === "user";
}

async function askGemini(config, messages) {
  const contents = [];
  for (const { role, text } of messages) {
    if (contents.length === 0 && role !== "user") continue;
    if (contents.at(-1)?.role === role) contents.at(-1).parts.push({ text });
    else contents.push({ role, parts: [{ text }] });
  }
  const response = await fetch(`https://generativelanguage.googleapis.com/v1beta/${config.chatModel}:generateContent`, {
    method: "POST", redirect: "error", signal: AbortSignal.timeout(8_000),
    headers: { "Content-Type": "application/json", "x-goog-api-key": config.geminiKey },
    body: JSON.stringify({
      systemInstruction: { parts: [{ text: "You are ArriveSafe’s conversational assistant. Continue the conversation using the provided chat. Keep replies brief and ask a concise follow-up if needed. You have no tools, GPS, contact list, or delivery receipts. Do not claim to have sent texts, changed a trip, or verified delivery. For such actions, direct the user to the app’s controls." }] },
      contents,
      generationConfig: { maxOutputTokens: 384 },
    }),
  });
  if (!response.ok) return null;
  const body = await response.json();
  return body.candidates?.[0]?.content?.parts?.filter((part) => !part.thought && typeof part.text === "string")
    .map((part) => part.text).join("").trim().slice(0, 4096) || null;
}

function openGemini(config) {
  const upstream = new URL("wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent");
  upstream.searchParams.set("key", config.geminiKey);
  return new WebSocket(upstream, {
    minVersion: "TLSv1.2", handshakeTimeout: 8_000, maxPayload: 1024 * 1024, perMessageDeflate: false,
  });
}

export function createLiveServer(config, openUpstream = () => openGemini(config), chatUpstream = (messages) => askGemini(config, messages)) {
  const sessions = new Map();
  const attempts = new Map();
  const liveAttempts = new Map();
  const chatAttempts = new Map();
  const sockets = new WebSocketServer({ noServer: true, maxPayload: 64 * 1024, perMessageDeflate: false });
  const permissions = () => ({
    liveVoice: config.liveEnabled && !!config.geminiKey,
    chat: !!config.chatModel && !!config.geminiKey,
  });
  let activeLive = null;

  function sessionFor(request) {
    const token = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(request.headers.authorization ?? "")?.[1];
    if (!token) return null;
    const key = tokenKey(token);
    const expires = sessions.get(key);
    return expires && expires > Date.now() ? { key, expires } : null;
  }

  const server = createServer({
    ...config.tls, minVersion: "TLSv1.2", requestTimeout: 10_000, headersTimeout: 8_000,
    connectionsCheckingInterval: 1_000, maxHeaderSize: 8192,
  }, async (request, response) => {
    try {
      if (request.url === "/v1/chat") {
        const session = sessionFor(request);
        if (!session) return json(response, 401, { error: "unauthorized" });
        if (request.method !== "POST") return json(response, 405, { error: "method_not_allowed" });
        if (!permissions().chat) return json(response, 403, { error: "chat_disabled" });
        if (!takeAttempt(chatAttempts, "chat", 10)) return json(response, 429, { error: "rate_limited" });
        const { messages } = await jsonBody(request, 64 * 1024) ?? {};
        if (!validChatHistory(messages)) return json(response, 400, { error: "invalid_history" });
        if (!sessionFor(request)) return json(response, 401, { error: "unauthorized" });
        const reply = await chatUpstream(messages).catch(() => null);
        if (!sessionFor(request)) return json(response, 401, { error: "unauthorized" });
        return reply ? json(response, 200, { reply }) : json(response, 502, { error: "assistant_unavailable" });
      }
      if (request.url !== "/v1/session") return json(response, 404, { error: "not_found" });
      if (request.method === "POST") {
        if (!takeAttempt(attempts, "all", 24) || !takeAttempt(attempts, request.socket.remoteAddress, 6)) {
          return json(response, 429, { error: "rate_limited" });
        }
        const supplied = await credentials(request);
        if (!supplied) return json(response, 400, { error: "invalid_request" });
        const passwordOk = await bcrypt.compare(supplied.password, config.passwordHash);
        const usernameOk = timingSafeEqual(digest(supplied.username), digest(config.username));
        if (!passwordOk || !usernameOk) return json(response, 401, { error: "invalid_credentials" });
        const token = randomBytes(32).toString("base64url");
        sessions.set(tokenKey(token), Date.now() + SESSION_MS);
        return json(response, 201, { token, expiresIn: SESSION_MS / 1000, permissions: permissions() });
      }
      const session = sessionFor(request);
      if (!session) return json(response, 401, { error: "unauthorized" });
      if (request.method === "GET") return json(response, 200, { permissions: permissions() });
      if (request.method === "DELETE") {
        sessions.delete(session.key);
        if (activeLive?.key === session.key) activeLive.close(1008, "Session ended");
        return json(response, 204);
      }
      return json(response, 405, { error: "method_not_allowed" });
    } catch {
      if (!response.headersSent && !response.destroyed) json(response, 500, { error: "server_error" });
    }
  });

  server.on("upgrade", (request, socket, head) => {
    const reject = (status) => socket.end(`HTTP/1.1 ${status}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
    if (request.url !== "/v1/live") return reject("404 Not Found");
    const session = sessionFor(request);
    if (!session) return reject("401 Unauthorized");
    if (!permissions().liveVoice) return reject("403 Forbidden");
    if (activeLive || !takeAttempt(liveAttempts, "all", 6)) return reject("429 Too Many Requests");
    sockets.handleUpgrade(request, socket, head, (phone) => relay(phone, session));
  });

  function relay(phone, session) {
    let provider;
    let ended = false;
    const pendingCalls = new Map();
    const cancelledCalls = new Map();
    let ready = false;
    let frames = 0;
    let frameWindow = Date.now();

    function close(code, reason) {
      if (ended) return;
      ended = true;
      clearTimeout(expiry);
      clearTimeout(setupTimeout);
      if (activeLive?.close === close) activeLive = null;
      if (provider?.readyState !== WebSocket.CLOSED) provider?.terminate();
      if (phone.readyState === WebSocket.OPEN) phone.close(code, reason);
    }

    const expiry = setTimeout(() => close(1008, "Live time limit reached"), Math.min(LIVE_MS, session.expires - Date.now()));
    const setupTimeout = setTimeout(() => close(1011, "Live voice unavailable"), 12_000);
    activeLive = { key: session.key, close };
    phone.on("error", () => close(1011, "Live connection ended"));
    phone.on("close", () => close(1000, "Live connection ended"));
    try {
      provider = openUpstream();
    } catch {
      return close(1011, "Live voice unavailable");
    }
    provider.on("error", () => close(1011, "Live voice unavailable"));
    provider.on("close", () => close(1000, "Live connection ended"));
    provider.on("open", () => provider.send(JSON.stringify(setupFrame(config.model))));

    phone.on("message", (data, binary) => {
      if (ended) return;
      if (!sessions.has(session.key) || Date.now() >= session.expires || !permissions().liveVoice) {
        return close(1008, "Live access ended");
      }
      if (Date.now() - frameWindow >= 1000) {
        frameWindow = Date.now();
        frames = 0;
      }
      if (++frames > 60 || binary || !ready) return close(1008, "Invalid Live request");
      try {
        const frame = JSON.parse(data.toString("utf8"));
        // An interruption can cancel a tool while Android is preparing its response.
        const replyableCalls = frame?.toolResponse ? new Map([...pendingCalls, ...cancelledCalls]) : pendingCalls;
        if (!validateClientFrame(frame, replyableCalls)) return close(1008, "Invalid Live request");
        if (frame.toolResponse) {
          const responses = frame.toolResponse.functionResponses.filter(({ id }) => {
            if (cancelledCalls.delete(id)) return false;
            return pendingCalls.delete(id);
          });
          if (responses.length === 0) return;
          frame.toolResponse.functionResponses = responses;
        }
        if (provider.bufferedAmount > MAX_BUFFER_BYTES) return close(1013, "Live connection busy");
        provider.send(JSON.stringify(frame));
      } catch {
        close(1008, "Invalid Live request");
      }
    });

    provider.on("message", (data) => {
      if (ended || phone.readyState !== WebSocket.OPEN) return;
      if (phone.bufferedAmount > MAX_BUFFER_BYTES) return close(1013, "Live connection busy");
      try {
        const frame = JSON.parse(data.toString("utf8"));
        if (frame.error) return close(1011, "Live voice unavailable");
        if (frame.setupComplete) {
          ready = true;
          clearTimeout(setupTimeout);
        }
        if (frame.toolCallCancellation) {
          for (const id of frame.toolCallCancellation.ids ?? []) {
            const name = pendingCalls.get(id);
            if (!name) continue;
            pendingCalls.delete(id);
            cancelledCalls.set(id, name);
            if (cancelledCalls.size > 32) cancelledCalls.delete(cancelledCalls.keys().next().value);
          }
        }
        if (frame.toolCall) {
          const calls = frame.toolCall.functionCalls;
          if (!Array.isArray(calls) || calls.length < 1 || calls.length > 8 || pendingCalls.size + calls.length > 24 ||
              !calls.every(validateToolCall) || new Set(calls.map(({ id }) => id)).size !== calls.length ||
              calls.some(({ id }) => pendingCalls.has(id) || cancelledCalls.has(id))) return close(1011, "Invalid Live tool request");
          for (const { id, name } of calls) pendingCalls.set(id, name);
        }
        phone.send(JSON.stringify(frame));
      } catch {
        close(1011, "Live voice unavailable");
      }
    });
  }

  const cleanup = setInterval(() => {
    const now = Date.now();
    for (const [key, expires] of sessions) if (expires <= now) sessions.delete(key);
    for (const [key, times] of attempts) if (times.at(-1) < now - 60_000) attempts.delete(key);
  }, 60_000).unref();
  server.on("close", () => {
    clearInterval(cleanup);
    sockets.close();
  });
  return server;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const { ARRIVESAFE_USER, ARRIVESAFE_PASSWORD_HASH, GEMINI_API_KEY, GEMINI_LIVE_MODEL, GEMINI_CHAT_MODEL,
    LIVE_VOICE_ENABLED, TLS_CERT_FILE, TLS_KEY_FILE, PORT = "8443", HOST = "127.0.0.1" } = process.env;
  const bcryptCost = Number(/^\$2[aby]\$(\d{2})\$[./A-Za-z0-9]{53}$/.exec(ARRIVESAFE_PASSWORD_HASH ?? "")?.[1]);
  const liveEnabled = LIVE_VOICE_ENABLED === "true";
  if (!ARRIVESAFE_USER || ARRIVESAFE_USER.length > 128 || !(bcryptCost >= 12 && bcryptCost <= 14) ||
      !TLS_CERT_FILE || !TLS_KEY_FILE ||
      (GEMINI_CHAT_MODEL && (!GEMINI_API_KEY || !/^models\/[a-zA-Z0-9._-]+$/.test(GEMINI_CHAT_MODEL))) ||
      (liveEnabled && (!GEMINI_API_KEY || !/^models\/[a-zA-Z0-9._-]+$/.test(GEMINI_LIVE_MODEL ?? "")))) {
    throw new Error("Set valid account, TLS and (when enabled) Gemini server configuration.");
  }
  createLiveServer({
    tls: { cert: readFileSync(TLS_CERT_FILE), key: readFileSync(TLS_KEY_FILE) },
    username: ARRIVESAFE_USER, passwordHash: ARRIVESAFE_PASSWORD_HASH, geminiKey: GEMINI_API_KEY,
    model: GEMINI_LIVE_MODEL, liveEnabled, chatModel: GEMINI_CHAT_MODEL,
  }).listen(Number(PORT), HOST);
}
