(() => {
  const $ = id => document.getElementById(id);
  const sync = window.LocalMusicSpeakerSync;
  const API = String(window.LOCALMUSIC_JAM_API || "").replace(/\/$/, "");
  const tone = $("tone");
  const state = { room: "", socket: null, enabled: false, offsetMs: 0, bestRttMs: Infinity,
    delayMs: 0, test: null, scheduled: 0, reconnect: 0 };
  const roomInput = $("room");
  roomInput.value = (new URLSearchParams(location.search).get("room") || "").toUpperCase().replace(/[^A-Z0-9]/g, "").slice(0, 6);
  roomInput.addEventListener("input", () => { roomInput.value = roomInput.value.toUpperCase().replace(/[^A-Z0-9]/g, "").slice(0, 6); });
  roomInput.addEventListener("keydown", event => { if (event.key === "Enter") join(roomInput.value); });
  $("join").addEventListener("click", () => join(roomInput.value));
  $("create").addEventListener("click", create);
  $("share").addEventListener("click", async () => {
    const url = location.origin + location.pathname + "?room=" + encodeURIComponent(state.room);
    if (navigator.share) await navigator.share({ title: "LocalMusic speaker test", url }).catch(() => {});
    else {
      try { await navigator.clipboard.writeText(url); $("roomStatus").textContent = "Link copied. Open it on your second phone."; }
      catch { $("roomStatus").textContent = url; }
    }
  });
  $("enable").addEventListener("click", async () => {
    try {
      tone.volume = .35;
      tone.currentTime = 0;
      await tone.play();
      state.enabled = true;
      $("enable").hidden = true;
      $("disable").hidden = false;
      $("speakerStatus").textContent = "Speaker on. You should hear a click once a second.";
      if ("mediaSession" in navigator) {
        navigator.mediaSession.metadata = new MediaMetadata({ title: "Speaker sync test", artist: "LocalMusic Jam" });
        navigator.mediaSession.playbackState = "playing";
      }
      if (state.test?.playing) align(true);
    } catch (error) { $("speakerStatus").textContent = "Sound did not start. Check your volume and tap Enable again."; }
  });
  $("disable").addEventListener("click", () => {
    state.enabled = false; tone.pause(); tone.playbackRate = 1;
    $("enable").hidden = false; $("disable").hidden = true;
    $("speakerStatus").textContent = "Sound stopped on this phone.";
    if ("mediaSession" in navigator) navigator.mediaSession.playbackState = "paused";
  });
  $("start").addEventListener("click", () => setTest("start"));
  $("stop").addEventListener("click", () => setTest("stop"));
  $("delay").addEventListener("input", () => {
    state.delayMs = Number($("delay").value);
    $("delayValue").textContent = state.delayMs + " ms";
    if (state.test?.playing && state.enabled) align(true);
  });
  document.addEventListener("visibilitychange", () => {
    if (!document.hidden && state.room) {
      syncClock().then(() => refreshRoom()).then(() => align(true)).catch(() => {});
    }
  });
  setInterval(() => {
    if (!document.hidden && state.room && state.enabled && state.test?.playing) align(false);
  }, 2500);
  if (roomInput.value.length === 6) join(roomInput.value);

  async function create() {
    if (!API) return message("Jam service is unavailable.");
    $("create").disabled = true;
    try {
      const response = await fetch(API + "/api/rooms", {
        method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ catalog: [] })
      });
      const body = await response.json();
      if (!response.ok) throw new Error(body.error || "Could not create a room");
      roomInput.value = body.roomCode;
      await join(body.roomCode);
    } catch (error) { message(error.message); }
    finally { $("create").disabled = false; }
  }
  async function join(code) {
    code = String(code || "").toUpperCase().replace(/[^A-Z0-9]/g, "");
    if (!/^[A-Z0-9]{6}$/.test(code)) return message("Enter a six-character room code.");
    if (!API) return message("Jam service is unavailable.");
    try {
      const response = await fetch(API + "/api/rooms/" + code, { cache: "no-store" });
      const body = await response.json();
      if (!response.ok || !body.room?.active) throw new Error(body.error || "This room is not active");
      state.room = code;
      roomInput.value = code;
      history.replaceState({}, "", "?room=" + encodeURIComponent(code));
      $("roomStatus").textContent = "Room " + code + " is ready. Share this code with your second phone.";
      $("share").hidden = false;
      $("enable").disabled = false;
      $("start").disabled = false;
      $("stop").disabled = false;
      $("speakerStatus").textContent = state.enabled ? "Speaker on." : "Tap Enable speaker on both phones.";
      accept(body.room.speakerTest);
      connect();
      syncClock().then(() => align(true)).catch(() => {});
    } catch (error) { message(error.message); }
  }
  function message(text) { $("roomStatus").textContent = text; }
  function connect() {
    if (state.socket) state.socket.close();
    clearTimeout(state.reconnect);
    const socket = new WebSocket(API.replace(/^http/, "ws") + "/api/rooms/" + state.room + "/events");
    state.socket = socket;
    socket.onmessage = event => {
      try { const body = JSON.parse(event.data); if (body.room) accept(body.room.speakerTest); } catch {}
    };
    socket.onclose = () => {
      if (state.socket === socket && state.room) state.reconnect = setTimeout(connect, 2000);
    };
  }
  async function refreshRoom() {
    if (!state.room) return;
    const response = await fetch(API + "/api/rooms/" + state.room, { cache: "no-store" });
    if (response.ok) accept((await response.json()).room?.speakerTest);
  }
  function accept(test) {
    if (!test || Number(test.epoch) < Number(state.test?.epoch || 0)) return;
    const changed = Number(test.epoch) !== Number(state.test?.epoch || 0);
    state.test = test;
    if (!test.playing) {
      if (changed) $("syncStatus").textContent = "Sync test ended. Tap Stop sound on this phone when done.";
      tone.playbackRate = 1;
    } else if (changed) align(true);
  }
  async function setTest(action) {
    if (!state.room) return;
    const button = $(action === "start" ? "start" : "stop");
    button.disabled = true;
    try {
      await syncClock();
      const response = await fetch(API + "/api/rooms/" + state.room + "/speaker-test", {
        method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ action })
      });
      const body = await response.json();
      if (!response.ok) throw new Error(body.error || "Could not start the test");
      accept(body.speakerTest);
    } catch (error) { $("syncStatus").textContent = error.message; }
    finally { button.disabled = false; }
  }
  async function syncClock() {
    const samples = [];
    for (let i = 0; i < 7; i++) {
      const before = Date.now();
      const response = await fetch(API + "/api/rooms/" + state.room + "/time", { cache: "no-store" });
      const after = Date.now();
      if (!response.ok) throw new Error("Clock check failed");
      const stamp = await response.json();
      const result = sync.sample(before, Number(stamp.receivedAt), Number(stamp.sentAt), after);
      if (Number.isFinite(result.offset) && Number.isFinite(result.rtt)) samples.push(result);
    }
    samples.sort((a, b) => a.rtt - b.rtt);
    if (samples.length) {
      const best = samples.slice(0, Math.min(3, samples.length));
      state.offsetMs = best.reduce((sum, sample) => sum + sample.offset, 0) / best.length;
      state.bestRttMs = best[0].rtt;
      $("syncStatus").textContent = "Clock checked · best network round trip " + Math.round(state.bestRttMs) + " ms.";
    }
  }
  function align(force) {
    if (!state.test?.playing) return;
    if (!state.enabled) {
      $("syncStatus").textContent = "Sync starts in the room. Tap Enable speaker on this phone.";
      return;
    }
    const until = Number(state.test.startAt) - (Date.now() + state.offsetMs);
    if (until > 0) {
      $("syncStatus").textContent = "Starting together in " + Math.ceil(until / 1000) + "…";
      if (force) {
        clearTimeout(state.scheduled);
        state.scheduled = setTimeout(() => align(true), until + 20);
      }
      return;
    }
    const cycle = Number.isFinite(tone.duration) && tone.duration > 0 ? tone.duration : 8;
    const expected = sync.phase(Date.now(), state.offsetMs, Number(state.test.startAt), state.delayMs, cycle);
    const actual = tone.currentTime % cycle;
    const drift = sync.drift(actual, expected, cycle);
    if (force || Math.abs(drift) > .14) {
      try { tone.currentTime = expected; } catch {}
      tone.playbackRate = 1;
    } else if (Math.abs(drift) > .035) {
      tone.playbackRate = sync.rate(drift);
    } else tone.playbackRate = 1;
    $("syncStatus").textContent = "Aligned · measured timing error " + Math.round(Math.abs(drift) * 1000) + " ms while this page is active.";
  }
})();
