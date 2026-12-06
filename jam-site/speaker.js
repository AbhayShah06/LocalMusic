/* A guest turns this on explicitly. The host remains the playback clock. */
(() => {
  const button = document.getElementById("speakerButton");
  const status = document.getElementById("speakerStatus");
  const wakeStatus = document.getElementById("speakerWakeStatus");
  const delayInput = document.getElementById("speakerDelay");
  const delayValue = document.getElementById("speakerDelayValue");
  const audio = document.getElementById("speakerAudio");
  const API = String(window.LOCALMUSIC_JAM_API || "").replace(/\/$/, "");
  const sync = window.LocalMusicSpeakerSync;
  const clientId = crypto.randomUUID ? crypto.randomUUID() : "00000000-0000-4000-8000-" + Math.random().toString(16).slice(2).padEnd(12, "0").slice(0, 12);
  let room = "", snapshot = null, enabled = false, needsGesture = false, offset = 0, activeUrl = "", failedUrl = "", heartbeat = null, heartbeatTicks = 0, initialSeek = false, lastSeek = 0, playPending = false, wakeLock = null;
  let delayMs = Math.max(-400, Math.min(400, Number(localStorage.getItem("jamSpeakerDelayMs")) || 0));
  delayInput.value = String(delayMs);
  delayValue.textContent = `${delayMs > 0 ? "+" : ""}${delayMs} ms`;
  delayInput.addEventListener("input", () => {
    delayMs = Number(delayInput.value);
    delayValue.textContent = `${delayMs > 0 ? "+" : ""}${delayMs} ms`;
    localStorage.setItem("jamSpeakerDelayMs", String(delayMs));
    follow();
  });
  audio.volume = .25;

  async function keepScreenAwake() {
    if (!enabled || document.hidden || wakeLock) return;
    if (!navigator.wakeLock?.request) { wakeStatus.textContent = "This browser cannot keep the screen awake. Set Auto-Lock manually."; return; }
    try {
      const lock = await navigator.wakeLock.request("screen");
      if (!enabled) { await lock.release(); return; }
      wakeLock = lock;
      wakeStatus.textContent = "Screen stays awake while this speaker is on. Lower brightness to save battery.";
      lock.addEventListener("release", () => { if (wakeLock === lock) wakeLock = null; });
    } catch { wakeStatus.textContent = "Screen wake was blocked. Set Auto-Lock manually if sound stops."; }
  }

  async function tellServer(on) {
    if (!room) return;
    const response = await fetch(`${API}/api/rooms/${room}/speaker`, {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ clientId, enabled: on }), keepalive: true
    });
    if (!response.ok) throw new Error("Could not connect this speaker");
  }
  async function readClock() {
    if (!room) return;
    const samples = [];
    await Promise.all(Array.from({ length: 5 }, async () => {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 1500);
      try {
        const before = Date.now();
        const response = await fetch(`${API}/api/rooms/${room}/time`, { cache: "no-store", signal: controller.signal });
        const data = await response.json();
        const after = Date.now();
        if (response.ok) samples.push(sync.sample(before, data.receivedAt, data.sentAt, after));
      } catch { } finally { clearTimeout(timer); }
    }));
    samples.sort((a, b) => a.rtt - b.rtt);
    if (samples.length) offset = samples.slice(0, 3).reduce((sum, sample) => sum + sample.offset, 0) / Math.min(3, samples.length);
  }
  function expected(playback) {
    const elapsed = playback.playing ? Math.max(0, Date.now() + offset - Number(playback.positionUpdatedAt || Date.now())) : 0;
    return Math.max(0, (Number(playback.positionMs || 0) + elapsed - delayMs) / 1000);
  }
  function targetInBuffer(target) {
    try {
      for (let i = 0; i < audio.buffered.length; i++)
        if (target >= audio.buffered.start(i) && target + .35 <= audio.buffered.end(i)) return true;
    } catch { }
    return false;
  }
  async function follow() {
    if (!enabled || !snapshot) return;
    const playback = snapshot.playback || {};
    if (!snapshot.active) { stop(); status.textContent = "This Jam ended."; return; }
    if (!playback.audioUrl) {
      audio.pause();
      status.textContent = playback.title ? "Waiting for a playable stream from the host. Downloads and phone files cannot play here yet." : "Waiting for the host to play a song.";
      return;
    }
    if (activeUrl !== playback.audioUrl) {
      activeUrl = playback.audioUrl;
      failedUrl = "";
      initialSeek = true;
      lastSeek = 0;
      audio.src = activeUrl;
      audio.load();
      if ("mediaSession" in navigator) navigator.mediaSession.metadata = new MediaMetadata({ title: playback.title || "Jam", artist: playback.artist || "LocalMusic", artwork: playback.artwork ? [{ src: playback.artwork }] : [] });
    }
    if (failedUrl === activeUrl) return;
    if (audio.readyState < 1) { status.textContent = "Buffering this song…"; return; }
    const target = expected(playback);
    if (Number.isFinite(audio.duration)) {
      const bounded = Math.min(Math.max(0, audio.duration - .2), target);
      if (initialSeek) {
        audio.currentTime = bounded;
        initialSeek = false;
        lastSeek = Date.now();
      } else {
        const plan = sync.correction(audio.currentTime, bounded, audio.readyState, audio.seeking, Date.now(), lastSeek, targetInBuffer(bounded));
        if (plan.seek) { audio.currentTime = bounded; lastSeek = Date.now(); }
        else audio.playbackRate = plan.rate;
      }
    }
    if (!playback.playing) { audio.pause(); status.textContent = "Paused by the host"; return; }
    if (audio.paused && !needsGesture && !playPending) {
      playPending = true;
      try { await audio.play(); status.textContent = "Playing with the Jam. Keep this page open for the best sync."; }
      catch { needsGesture = true; button.textContent = "Tap to allow sound"; status.textContent = "Your browser needs another tap to start audio."; }
      finally { playPending = false; }
    }
  }
  async function stop() {
    enabled = false; needsGesture = false; clearInterval(heartbeat); heartbeat = null;
    const lock = wakeLock; wakeLock = null; if (lock) lock.release().catch(() => {});
    wakeStatus.textContent = "";
    audio.pause(); audio.removeAttribute("src"); audio.load(); activeUrl = ""; failedUrl = ""; initialSeek = false; playPending = false;
    button.textContent = "Use this phone as a speaker";
    status.textContent = "Speaker off";
    try { await tellServer(false); } catch { }
  }
  button.addEventListener("click", async () => {
    if (enabled && needsGesture) {
      needsGesture = false;
      const stream = snapshot?.playback?.audioUrl;
      if (stream && activeUrl !== stream) { activeUrl = stream; audio.src = stream; audio.load(); }
      audio.play().then(() => { button.textContent = "Stop speaker"; follow(); }).catch(() => { needsGesture = true; button.textContent = "Tap to allow sound"; });
      return;
    }
    if (enabled) { await stop(); return; }
    if (!room) { status.textContent = "Join the Jam first."; return; }
    enabled = true; button.textContent = "Stop speaker";
    status.textContent = "Connecting to the host…";
    keepScreenAwake();
    try {
      await tellServer(true);
      await readClock();
      if (!heartbeat) heartbeat = setInterval(() => {
        tellServer(true).catch(() => {});
        if (++heartbeatTicks % 4 === 0) readClock().catch(() => {});
      }, 15000);
      await follow();
    } catch (error) { await stop(); status.textContent = error.message || "Could not start speaker"; }
  });
  audio.addEventListener("error", () => { if (enabled) { failedUrl = activeUrl; status.textContent = "This stream could not play on this phone. Try the next song."; } });
  audio.addEventListener("waiting", () => { if (enabled) status.textContent = "Buffering…"; });
  audio.addEventListener("playing", () => { if (enabled) status.textContent = "Playing with the Jam"; });
  audio.addEventListener("loadedmetadata", follow);
  window.addEventListener("jam-state", event => { room = event.detail.room; snapshot = event.detail.data; follow(); });
  document.addEventListener("visibilitychange", () => { if (!document.hidden && enabled) { keepScreenAwake(); tellServer(true).catch(() => {}); readClock().then(follow); } });
  setInterval(() => { if (enabled && !document.hidden) follow(); }, 1200);
})();
