import { DurableObject } from "cloudflare:workers";

const json = (value, status = 200, extra = {}) => new Response(JSON.stringify(value), {
  status, headers: { "content-type": "application/json; charset=utf-8", ...extra }
});
const code = () => {
  const alphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
  const bytes = crypto.getRandomValues(new Uint8Array(6));
  return Array.from(bytes, value => alphabet[value % alphabet.length]).join("");
};
const token = () => crypto.randomUUID() + crypto.randomUUID();

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const cors = corsHeaders(request, env);
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: cors });
    if (url.pathname === "/api/health") return json({ ok: true }, 200, cors);
    const sync = url.pathname.match(/^\/api\/sync\/([a-f0-9]{64})\/phone$/);
    if (sync && (request.method === "GET" || request.method === "PUT" || request.method === "DELETE")) {
      const id = env.SYNC_VAULTS.idFromName(sync[1]);
      const response = await env.SYNC_VAULTS.get(id).fetch(new Request("https://vault/phone", request));
      const headers = new Headers(response.headers); Object.entries(cors).forEach(([key, value]) => headers.set(key, value));
      return new Response(response.body, { status: response.status, headers });
    }
    if (url.pathname === "/api/rooms" && request.method === "POST") {
      const limited = await limitRequest(env.ROOM_CREATION_LIMIT, request, cors);
      if (limited) return limited;
      const roomCode = code();
      const id = env.JAM_ROOMS.idFromName(roomCode);
      const response = await env.JAM_ROOMS.get(id).fetch(new Request("https://room/create", request));
      const body = await response.json();
      return json({ ...body, roomCode }, response.status, cors);
    }
    const match = url.pathname.match(/^\/api\/rooms\/([A-Z0-9]{6})(\/.*)?$/);
    if (!match) return json({ error: "Not found" }, 404, cors);
    const roomCode = match[1];
    const suffix = match[2] || "/";
    if (request.method === "POST" && suffix === "/search") {
      const limited = await limitRequest(env.ROOM_SEARCH_LIMIT, request, cors, roomCode);
      if (limited) return limited;
    } else if (request.method === "POST" && (suffix === "/queue" || suffix === "/control" || suffix === "/speaker-test" || suffix === "/speaker")) {
      const limited = await limitRequest(env.ROOM_ACTION_LIMIT, request, cors, roomCode);
      if (limited) return limited;
    }
    const id = env.JAM_ROOMS.idFromName(roomCode);
    const target = new URL(request.url); target.hostname = "room"; target.pathname = suffix;
    const response = await env.JAM_ROOMS.get(id).fetch(new Request(target, request));
    const headers = new Headers(response.headers); Object.entries(cors).forEach(([key, value]) => headers.set(key, value));
    return new Response(response.body, { status: response.status, headers, webSocket: response.webSocket });
  }
};

async function limitRequest(limiter, request, cors, roomCode = "") {
  // Cloudflare sets this header at the edge. Never trust a caller-supplied
  // X-Forwarded-For value; clients could rotate it to evade the limit.
  const key = `${roomCode}:${request.headers.get("cf-connecting-ip") || "unknown"}`;
  const { success } = await limiter.limit({ key });
  return success ? null : json({ error: "Too many requests. Try again in a minute." }, 429,
    { ...cors, "retry-after": "60", "cache-control": "no-store" });
}

function corsHeaders(request, env) {
  const origin = request.headers.get("origin") || "";
  const allowed = origin === env.SITE_ORIGIN || origin === "https://abhayshah06.github.io" || /^https:\/\/[a-z0-9-]+\.vercel\.app$/.test(origin) || origin.startsWith("http://localhost:");
  return {
    "access-control-allow-origin": allowed ? origin : env.SITE_ORIGIN,
    "access-control-allow-methods": "GET,POST,PUT,DELETE,OPTIONS",
    "access-control-allow-headers": "content-type,authorization",
    "vary": "Origin"
  };
}

export class SyncVault extends DurableObject {
  async fetch(request) {
    if (request.method === "GET") {
      const blob = await this.ctx.storage.get("phone");
      return blob ? json(blob) : json({ error: "No phone snapshot yet" }, 404);
    }
    if (request.method === "PUT") {
      const text = await request.text();
      if (text.length > 1_000_000) return json({ error: "Snapshot too large" }, 413);
      let value;
      try { value = JSON.parse(text); } catch { return json({ error: "Invalid snapshot" }, 400); }
      if (!/^[A-Za-z0-9_-]{16}$/.test(value.nonce || "") || !/^[A-Za-z0-9_-]{20,900000}$/.test(value.ciphertext || "")) return json({ error: "Invalid encrypted snapshot" }, 400);
      await this.ctx.storage.put("phone", { nonce: value.nonce, ciphertext: value.ciphertext, updatedAt: Date.now() });
      return json({ ok: true });
    }
    if (request.method === "DELETE") { await this.ctx.storage.delete("phone"); return json({ ok: true }); }
    return json({ error: "Not found" }, 404);
  }
}

export class JamRoom extends DurableObject {
  constructor(ctx, env) { super(ctx, env); this.ctx = ctx; this.env = env; }

  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/create" && request.method === "POST") return this.create(request);
    if (url.pathname === "/" && request.method === "GET") return this.snapshotResponse(request);
    if (url.pathname === "/queue" && request.method === "POST") return this.add(request);
    if (url.pathname === "/control" && request.method === "POST") return this.control(request);
    if (url.pathname === "/playback" && request.method === "POST") return this.playback(request);
    if (url.pathname === "/time" && request.method === "GET") return this.time();
    if (url.pathname === "/speaker-test" && request.method === "POST") return this.speakerTest(request);
    if (url.pathname === "/speaker" && request.method === "POST") return this.speaker(request);
    if (url.pathname === "/search" && request.method === "POST") return this.search(request);
    const results = url.pathname.match(/^\/search\/([a-f0-9-]{36})\/results$/);
    if (results && request.method === "POST") return this.searchResults(request, results[1]);
    const audio = url.pathname.match(/^\/audio\/([A-Za-z0-9_-]{8,64})$/);
    if (audio && request.method === "PUT") return this.putAudio(request, audio[1]);
    if (audio && (request.method === "GET" || request.method === "HEAD")) return this.getAudio(request, audio[1]);
    if (url.pathname === "/close" && request.method === "POST") return this.close(request);
    if (url.pathname === "/events" && request.headers.get("upgrade") === "websocket") return this.connect();
    return json({ error: "Not found" }, 404);
  }

  async create(request) {
    if (await this.ctx.storage.get("room")) return json({ error: "Room exists" }, 409);
    const input = await request.json().catch(() => ({}));
    const catalog = sanitizeCatalog(input.catalog);
    const hostToken = token();
    const room = { active: true, createdAt: Date.now(), updatedAt: Date.now(), hostToken, catalog, queue: [], searches: [], controls: [], playback: { title: "", artist: "", playing: false, upcoming: [] }, revision: 1 };
    await this.ctx.storage.put("room", room);
    await this.ctx.storage.setAlarm(Date.now() + 12 * 60 * 60 * 1000);
    return json({ hostToken, room: publicRoom(room) }, 201);
  }

  async snapshotResponse(request) {
    const room = await this.ctx.storage.get("room");
    return room ? json({ room: publicRoom(room, authorized(request, room.hostToken)) }) : json({ error: "Jam not found" }, 404);
  }

  async add(request) {
    const room = await this.ctx.storage.get("room");
    if (!room) return json({ error: "Jam not found" }, 404);
    if (!room.active) return json({ error: "This Jam is closed" }, 410);
    if (room.queue.length >= 200) return json({ error: "The queue is full" }, 409);
    const input = await request.json().catch(() => ({}));
    const track = room.catalog.find(item => item.id === String(input.trackId || ""));
    if (!track) return json({ error: "Song not found" }, 404);
    const guest = String(input.guest || "Guest").trim().slice(0, 28) || "Guest";
    const requestId = String(input.requestId || "").slice(0, 80); const now = Date.now();
    const duplicate = room.queue.find(item => (requestId && item.requestId === requestId) || (item.trackId === track.id && item.guest === guest && now - item.addedAt < 12_000));
    if (duplicate) return json({ ok: true, duplicate: true, entry: duplicate, revision: room.revision }, 200);
    const placement = input.placement === "next" ? "next" : "end";
    const entry = { id: crypto.randomUUID(), requestId, trackId: track.id, title: track.title, artist: track.artist, guest, placement, addedAt: now };
    room.queue.push(entry); room.updatedAt = Date.now(); room.revision += 1;
    await this.ctx.storage.put("room", room); this.broadcast(room);
    return json({ ok: true, entry, revision: room.revision }, 201);
  }

  async control(request) {
    const room = await this.ctx.storage.get("room"); if (!room) return json({ error: "Jam not found" }, 404); if (!room.active) return json({ error: "This Jam is closed" }, 410);
    const input = await request.json().catch(() => ({})); const action = String(input.action || "");
    if (!new Set(["previous", "toggle", "next", "move", "play", "reorder", "seek"]).has(action)) return json({ error: "Unknown control" }, 400);
    const requestedPosition = Number(input.positionMs);
    if (action === "seek" && (!Number.isFinite(requestedPosition) || requestedPosition < 0 || requestedPosition > 86400000 || Number(input.index) !== (room.playback?.currentIndex || 0) + (room.playback?.queueOffset || 0) || String(input.title || "") !== room.playback?.title || !room.playback?.durationMs)) return json({ error: "Song changed. Try seeking again." }, 409);
    room.controls ||= []; const requestId = String(input.requestId || "").slice(0, 80); const duplicate = room.controls.find(item => requestId && item.requestId === requestId); if (duplicate) return json({ ok: true, duplicate: true, control: duplicate }, 200);
    const absolute = Boolean(input.absolute), maxIndex = absolute ? 100000 : 199;
    const control = { id: crypto.randomUUID(), requestId, action, guest: String(input.guest || "Guest").trim().slice(0, 28) || "Guest", index: Math.max(-1, Math.min(maxIndex, Number(input.index) || 0)), toIndex: Math.max(-1, Math.min(maxIndex, Number(input.toIndex) || 0)), direction: Math.sign(Number(input.direction) || 0), absolute, positionMs: action === "seek" ? Math.round(Math.min(requestedPosition, room.playback.durationMs)) : -1, createdAt: Date.now() };
    room.controls.push(control); room.controls = room.controls.slice(-80); room.updatedAt = Date.now(); room.revision += 1; await this.ctx.storage.put("room", room); this.broadcast(room); return json({ ok: true, control }, 201);
  }

  async playback(request) {
    const room = await this.ctx.storage.get("room"); if (!room) return json({ error: "Jam not found" }, 404); if (!authorized(request, room.hostToken)) return json({ error: "Host access required" }, 401);
    const input = await request.json().catch(() => ({})); const cleanItem = item => ({ title: String(item?.title || "Unknown title").slice(0, 160), artist: String(item?.artist || "Unknown artist").slice(0, 160), artwork: safeArtwork(item?.artwork), source: new Set(["jam", "autoplay", "manual"]).has(item?.source) ? item.source : "manual", addedBy: String(item?.addedBy || "").slice(0, 28) });
    const sequence = Math.max(0, Number(input.sequence) || 0), previousSequence = Math.max(0, Number(room.playback?.sequence) || 0);
    if (sequence && previousSequence && sequence < previousSequence) return json({ ok: true, stale: true, revision: room.revision });
    const queue = Array.isArray(input.queue) ? input.queue.slice(0, 200).map(cleanItem) : [];
    const currentIndex = Math.max(-1, Math.min(queue.length - 1, Number(input.currentIndex) || 0));
    const upcoming = queue.length ? queue.slice(currentIndex + 1) : Array.isArray(input.upcoming) ? input.upcoming.slice(0, 200).map(cleanItem) : [];
    const queueOffset = Math.max(0, Math.min(100000, Number(input.queueOffset) || 0));
    room.playback = { title: String(input.title || "").slice(0, 160), artist: String(input.artist || "").slice(0, 160), artwork: safeArtwork(input.artwork), trackId: String(input.trackId || "").slice(0, 700), audioUrl: safeAudio(input.audioUrl), playing: Boolean(input.playing), queue, currentIndex, queueOffset, upcoming, sequence, positionMs: Math.max(0, Number(input.positionMs) || 0), durationMs: Math.max(0, Number(input.durationMs) || 0), positionUpdatedAt: Date.now() }; room.updatedAt = Date.now(); room.revision += 1; await this.ctx.storage.put("room", room); this.broadcast(room); return json({ ok: true, revision: room.revision });
  }

  async speaker(request) {
    const room = await this.ctx.storage.get("room");
    if (!room) return json({ error: "Jam not found" }, 404);
    if (!room.active) return json({ error: "This Jam is closed" }, 410);
    const input = await request.json().catch(() => ({}));
    const clientId = String(input.clientId || "");
    if (!/^[a-f0-9-]{36}$/.test(clientId)) return json({ error: "Invalid speaker" }, 400);
    const now = Date.now();
    room.speakers ||= {};
    for (const [id, seen] of Object.entries(room.speakers)) if (now - seen > 45_000) delete room.speakers[id];
    const wasRequested = Object.keys(room.speakers).length > 0;
    if (input.enabled === true && !room.speakers[clientId] && Object.keys(room.speakers).length >= 32)
      return json({ error: "This Jam has enough speakers connected" }, 409);
    if (input.enabled === true) room.speakers[clientId] = now;
    else delete room.speakers[clientId];
    const requested = Object.keys(room.speakers).length > 0;
    if (requested !== wasRequested) { room.revision += 1; room.updatedAt = now; }
    await this.ctx.storage.put("room", room);
    if (requested !== wasRequested) this.broadcast(room);
    return json({ ok: true, speakerRequested: requested });
  }

  time() {
    const receivedAt = Date.now();
    return json({ receivedAt, sentAt: Date.now() }, 200, { "cache-control": "no-store" });
  }

  async speakerTest(request) {
    const room = await this.ctx.storage.get("room");
    if (!room) return json({ error: "Jam not found" }, 404);
    if (!room.active) return json({ error: "This Jam is closed" }, 410);
    const input = await request.json().catch(() => ({}));
    const action = String(input.action || "");
    if (action !== "start" && action !== "stop") return json({ error: "Unknown speaker test action" }, 400);
    const now = Date.now();
    if (now - Number(room.speakerTest?.updatedAt || 0) < 1500) return json({ error: "Wait a moment before restarting the test" }, 429);
    room.speakerTest = {
      epoch: Number(room.speakerTest?.epoch || 0) + 1,
      playing: action === "start",
      startAt: action === "start" ? now + 3000 : 0,
      updatedAt: now,
      audio: "built-in-test-tone"
    };
    room.updatedAt = now; room.revision += 1;
    await this.ctx.storage.put("room", room); this.broadcast(room);
    return json({ ok: true, speakerTest: room.speakerTest }, 200);
  }

  async search(request) {
    const room = await this.ctx.storage.get("room");
    if (!room) return json({ error: "Jam not found" }, 404);
    if (!room.active) return json({ error: "This Jam is closed" }, 410);
    const input = await request.json().catch(() => ({}));
    const query = String(input.query || "").trim().replace(/\s+/g, " ").slice(0, 120);
    if (query.length < 2) return json({ error: "Search is too short" }, 400);
    room.searches ||= [];
    const recent = room.searches.find(item => item.query.toLowerCase() === query.toLowerCase() && Date.now() - item.createdAt < 10 * 60 * 1000);
    if (recent) return json({ ok: true, search: recent }, 200);
    const search = { id: crypto.randomUUID(), query, status: "pending", createdAt: Date.now() };
    room.searches.push(search); room.searches = room.searches.slice(-30); room.updatedAt = Date.now(); room.revision += 1;
    await this.ctx.storage.put("room", room); this.broadcast(room);
    const endpoint = this.env.SEARCH_API;
    if (endpoint) {
      try {
        const response = await fetch(`${endpoint}?q=${encodeURIComponent(query)}`);
        if (response.ok) {
          const body = await response.json(); const additions = sanitizeCatalog(body.tracks);
          const known = new Set(room.catalog.map(item => item.id)); for (const item of additions) if (!known.has(item.id)) { room.catalog.push(item); known.add(item.id); }
          room.catalog = room.catalog.slice(-1200); search.status = "ready"; search.resultCount = additions.length; room.updatedAt = Date.now(); room.revision += 1;
          await this.ctx.storage.put("room", room); this.broadcast(room);
          return json({ ok: true, search, count: additions.length }, 200);
        }
      } catch { }
    }
    return json({ ok: true, search }, 202);
  }

  async searchResults(request, searchId) {
    const room = await this.ctx.storage.get("room");
    if (!room) return json({ error: "Jam not found" }, 404);
    if (!authorized(request, room.hostToken)) return json({ error: "Host access required" }, 401);
    const search = (room.searches || []).find(item => item.id === searchId);
    if (!search) return json({ error: "Search not found" }, 404);
    const input = await request.json().catch(() => ({})); const additions = sanitizeCatalog(input.catalog);
    const known = new Set(room.catalog.map(item => item.id)); for (const item of additions) if (!known.has(item.id)) { room.catalog.push(item); known.add(item.id); }
    room.catalog = room.catalog.slice(-1200); search.status = "ready"; search.resultCount = additions.length; room.updatedAt = Date.now(); room.revision += 1;
    await this.ctx.storage.put("room", room); this.broadcast(room);
    return json({ ok: true, count: additions.length, revision: room.revision });
  }

  // Songs for guest phones: the host uploads a few MB per track, guests download it from here.
  // That works on any network, unlike the YouTube link, which is tied to the host's address.
  async putAudio(request, key) {
    const room = await this.ctx.storage.get("room");
    if (!room) return json({ error: "Jam not found" }, 404);
    if (!authorized(request, room.hostToken)) return json({ error: "Host access required" }, 401);
    if (!room.active) return json({ error: "This Jam is closed" }, 410);
    const type = /^audio\/(mp4|webm|mpeg|ogg|aac)$/.test(request.headers.get("content-type") || "") ? request.headers.get("content-type") : "audio/mp4";
    const bytes = new Uint8Array(await request.arrayBuffer());
    if (!bytes.length || bytes.length > 14_000_000) return json({ error: "Song is empty or too large" }, 413);
    const CHUNK = 1_000_000, chunks = Math.ceil(bytes.length / CHUNK);
    for (let i = 0; i < chunks; i++) await this.ctx.storage.put(`audio:${key}:${i}`, bytes.slice(i * CHUNK, (i + 1) * CHUNK));
    await this.ctx.storage.put(`audiometa:${key}`, { size: bytes.length, type, chunks, at: Date.now() });
    let keys = (await this.ctx.storage.get("audioKeys")) || [];
    keys = keys.filter(value => value !== key); keys.push(key);
    while (keys.length > 6) await this.dropAudio(keys.shift());
    await this.ctx.storage.put("audioKeys", keys);
    return json({ ok: true, size: bytes.length });
  }

  async dropAudio(key) {
    const meta = await this.ctx.storage.get(`audiometa:${key}`);
    if (meta) for (let i = 0; i < meta.chunks; i++) await this.ctx.storage.delete(`audio:${key}:${i}`);
    await this.ctx.storage.delete(`audiometa:${key}`);
  }

  async getAudio(request, key) {
    const meta = await this.ctx.storage.get(`audiometa:${key}`);
    if (!meta) return json({ error: "Song not ready" }, 404);
    let start = 0, end = meta.size - 1, partial = false;
    const range = /^bytes=(\d*)-(\d*)$/.exec(request.headers.get("range") || "");
    if (range && (range[1] || range[2])) {
      if (range[1]) { start = Number(range[1]); if (range[2]) end = Math.min(end, Number(range[2])); }
      else { start = Math.max(0, meta.size - Number(range[2])); }
      if (start > end || start >= meta.size) return new Response(null, { status: 416, headers: { "content-range": `bytes */${meta.size}` } });
      partial = true;
    }
    const headers = { "content-type": meta.type, "accept-ranges": "bytes", "content-length": String(end - start + 1), "cache-control": "private, max-age=3600" };
    if (partial) headers["content-range"] = `bytes ${start}-${end}/${meta.size}`;
    if (request.method === "HEAD") return new Response(null, { status: partial ? 206 : 200, headers });
    const CHUNK = 1_000_000, out = new Uint8Array(end - start + 1);
    for (let i = Math.floor(start / CHUNK); i <= Math.floor(end / CHUNK); i++) {
      const part = await this.ctx.storage.get(`audio:${key}:${i}`);
      if (!part) return json({ error: "Song not ready" }, 404);
      const from = Math.max(start, i * CHUNK), to = Math.min(end, i * CHUNK + part.length - 1);
      out.set(part.subarray(from - i * CHUNK, to - i * CHUNK + 1), from - start);
    }
    return new Response(out, { status: partial ? 206 : 200, headers });
  }

  async clearAudio() { for (const key of (await this.ctx.storage.get("audioKeys")) || []) await this.dropAudio(key); await this.ctx.storage.delete("audioKeys"); }

  async close(request) {
    const room = await this.ctx.storage.get("room");
    if (!room) return json({ error: "Jam not found" }, 404);
    if (!authorized(request, room.hostToken)) return json({ error: "Host access required" }, 401);
    room.active = false; room.updatedAt = Date.now(); room.revision += 1;
    await this.ctx.storage.put("room", room); this.broadcast(room);
    await this.clearAudio();
    return json({ ok: true });
  }

  connect() {
    const pair = new WebSocketPair();
    this.ctx.acceptWebSocket(pair[1]);
    this.ctx.storage.get("room").then(room => { if (room) pair[1].send(JSON.stringify({ type: "state", room: publicRoom(room, false) })); });
    return new Response(null, { status: 101, webSocket: pair[0] });
  }

  async webSocketMessage() { }
  async webSocketClose(ws) { ws.close(1000, "Jam closed"); }
  async alarm() { const room = await this.ctx.storage.get("room"); if (room) { room.active = false; await this.ctx.storage.put("room", room); this.broadcast(room); await this.clearAudio(); } }
  broadcast(room) { const message = JSON.stringify({ type: "state", room: publicRoom(room, false) }); for (const ws of this.ctx.getWebSockets()) try { ws.send(message); } catch { } }
}

function sanitizeCatalog(value) {
  if (!Array.isArray(value)) return [];
  const seen = new Set(); const catalog = [];
  for (const raw of value.slice(0, 1200)) {
    const id = String(raw?.id || "").slice(0, 700);
    if (!id || seen.has(id)) continue; seen.add(id);
    catalog.push({ id, title: String(raw?.title || "Unknown title").slice(0, 160), artist: String(raw?.artist || "Unknown artist").slice(0, 160), album: String(raw?.album || "").slice(0, 160), artwork: safeArtwork(raw?.artwork) });
  }
  return catalog;
}
function publicRoom(room, host) { const value = { active: room.active, createdAt: room.createdAt, updatedAt: room.updatedAt, catalog: room.catalog, queue: room.queue, searches: room.searches || [], playback: room.playback || { title: "", artist: "", playing: false, upcoming: [] }, speakerRequested: Object.values(room.speakers || {}).some(seen => Date.now() - seen < 45_000), speakerTest: room.speakerTest || null, revision: room.revision }; if (host) value.controls = room.controls || []; return value; }
function authorized(request, hostToken) { return request.headers.get("authorization") === `Bearer ${hostToken}`; }
function safeArtwork(value) { const url = String(value || "").slice(0, 900); return /^https:\/\//.test(url) ? url : ""; }
function safeAudio(value) {
  const text = String(value || "");
  if (text.length > 3000) return "";
  try {
    const url = new URL(text);
    if (url.protocol === "https:" && url.hostname.endsWith(".workers.dev") && /^\/api\/rooms\/[A-Z0-9]{6}\/audio\/[A-Za-z0-9_-]{8,64}$/.test(url.pathname)) return text;
    return url.protocol === "https:" && (url.hostname === "googlevideo.com" || url.hostname.endsWith(".googlevideo.com") || url.hostname === "sndcdn.com" || url.hostname.endsWith(".sndcdn.com")) ? text : "";
  } catch { return ""; }
}
