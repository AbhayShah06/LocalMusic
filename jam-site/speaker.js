/* A guest turns this on explicitly. The host remains the playback clock. */
(() => {
  const button = document.getElementById("speakerButton");
  const status = document.getElementById("speakerStatus");
  const wakeStatus = document.getElementById("speakerWakeStatus");
  const audio = document.getElementById("speakerAudio");
  const resync = document.getElementById("resyncButton");
  const debug = /[?&]debug\b/.test(location.search);
  let recent = [], lastRtt = 0;
  const API = String(window.LOCALMUSIC_JAM_API || "").replace(/\/$/, "");
  const sync = window.LocalMusicSpeakerSync;
  const clientId = crypto.randomUUID ? crypto.randomUUID() : "00000000-0000-4000-8000-" + Math.random().toString(16).slice(2).padEnd(12, "0").slice(0, 12);
  let room = "", snapshot = null, enabled = false, needsGesture = false, offset = 0, clockKnown = false, activeUrl = "", failedUrl = "", heartbeat = null, heartbeatTicks = 0, initialSeek = false, lastSeek = 0, playPending = false, wakeLock = null;
  audio.volume = .25;

  async function keepScreenAwake() {
    if (!enabled || document.hidden || wakeLock) return;
    if (!navigator.wakeLock?.request) { wakeStatus.textContent = "This browser cannot keep the screen awake. Set Auto-Lock manually."; return; }
    try {
      const lock = await navigator.wakeLock.request("screen");
      if (!enabled) { await lock.release(); return; }
      wakeLock = lock;
      wakeStatus.textContent = "Screen stays awake while the speaker is on.";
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
    // One request at a time: parallel requests queue behind each other and skew the round trip.
    for (let i = 0; i < 6; i++) {
      if (i) await new Promise(resolve => setTimeout(resolve, 200));
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 1500);
      try {
        const before = Date.now();
        const response = await fetch(`${API}/api/rooms/${room}/time`, { cache: "no-store", signal: controller.signal });
        const data = await response.json();
        const after = Date.now();
        if (response.ok) samples.push(sync.sample(before, data.receivedAt, data.sentAt, after));
      } catch { } finally { clearTimeout(timer); }
    }
    // The fastest round trip has the least queueing noise. Blend it in so one odd sample cannot jerk the clock.
    // Keep the last couple of minutes of samples and trust the one with the shortest round trip.
    // A phone's clock barely drifts in that time, and a fast round trip is the least distorted by network delay.
    const now = Date.now();
    for (const item of samples) recent.push({ ...item, at: now });
    recent = recent.filter(item => now - item.at < 120000).slice(-24);
    if (recent.length) {
      const best = recent.reduce((a, b) => (b.rtt < a.rtt ? b : a));
      offset = best.offset; lastRtt = best.rtt;
      clockKnown = true;
    }
  }
  function expected(playback) {
    const elapsed = playback.playing ? Math.max(0, Date.now() + offset - Number(playback.positionUpdatedAt || Date.now())) : 0;
    return Math.max(0, (Number(playback.positionMs || 0) + elapsed) / 1000);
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
      status.textContent = playback.title ? "This song isn't ready yet. The host is still sending it, or it can't be played here." : "Waiting for the host to play a song.";
      return;
    }
    // Songs on the Jam server are played through Web Audio, started at an exact moment on the synced clock.
    // If the browser cannot download or decode one, this falls through to the normal audio player below.
    const engine = window.LocalMusicWebAudio;
    if (engine && engine.handles(playback.audioUrl)) {
      if (!audio.paused) audio.pause();
      const mode = engine.follow(playback, () => Date.now() + offset);
      if (mode === "locked") { needsGesture = true; button.textContent = "Tap to allow sound"; status.textContent = "Your browser needs a tap to start audio."; }
      else {
        status.textContent = mode === "loading" ? "Downloading this song…" : mode === "paused" ? "Paused by the host" : "Playing in sync. Keep this page open.";
        if (needsGesture) { needsGesture = false; button.textContent = "Stop speaker"; }
      }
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
    {
      // Streamed MP4 can report no length (0, NaN or Infinity) on iPhone. Still follow the host in that case.
      const known = Number.isFinite(audio.duration) && audio.duration > 0;
      const bounded = known ? Math.min(Math.max(0, audio.duration - .2), target) : target;
      if (initialSeek) {
        audio.currentTime = bounded;
        initialSeek = false;
        lastSeek = 0;
      } else {
        const plan = sync.correction(audio.currentTime, bounded, audio.readyState, audio.seeking, Date.now(), lastSeek, targetInBuffer(bounded));
        if (plan.seek) { audio.currentTime = bounded; lastSeek = Date.now(); }
        else if (Math.abs(audio.playbackRate - plan.rate) > .001) audio.playbackRate = plan.rate;
      }
    }
    if (!playback.playing) { audio.pause(); status.textContent = "Paused by the host"; return; }
    if (audio.paused && !needsGesture && !playPending) {
      playPending = true;
      try { await audio.play(); status.textContent = "Playing in sync. Keep this page open."; }
      catch { needsGesture = true; button.textContent = "Tap to allow sound"; status.textContent = "Your browser needs another tap to start audio."; }
      finally { playPending = false; }
    }
  }
  async function stop() {
    enabled = false; needsGesture = false; clearInterval(heartbeat); heartbeat = null;
    const lock = wakeLock; wakeLock = null; if (lock) lock.release().catch(() => {});
    wakeStatus.textContent = "";
    window.LocalMusicWebAudio?.stop();
    resync.hidden = true;
    audio.pause(); audio.removeAttribute("src"); audio.load(); activeUrl = ""; failedUrl = ""; initialSeek = false; playPending = false;
    button.textContent = "Use this phone as a speaker";
    status.textContent = "Speaker off";
    try { await tellServer(false); } catch { }
  }
  resync.addEventListener("click", async () => {
    const playback = snapshot && snapshot.playback;
    if (!enabled || !playback) return;
    resync.disabled = true;
    const before = status.textContent;
    status.textContent = "Re-syncing…";
    try {
      recent = [];
      await readClock();
      const engine = window.LocalMusicWebAudio;
      if (engine && engine.handles(playback.audioUrl)) engine.restart();
      else if (audio.readyState >= 1) { audio.currentTime = expected(playback); audio.playbackRate = 1; }
    } catch { }
    await follow();
    if (status.textContent === "Re-syncing…") status.textContent = before;
    resync.disabled = false;
  });
  button.addEventListener("click", async () => {
    if (enabled && needsGesture) {
      needsGesture = false;
      window.LocalMusicWebAudio?.unlock(() => follow());
      const stream = snapshot?.playback?.audioUrl;
      if (window.LocalMusicWebAudio?.handles(stream)) { button.textContent = "Stop speaker"; follow(); return; }
      if (stream && activeUrl !== stream) { activeUrl = stream; audio.src = stream; audio.load(); }
      audio.play().then(() => { button.textContent = "Stop speaker"; follow(); }).catch(() => { needsGesture = true; button.textContent = "Tap to allow sound"; });
      return;
    }
    if (enabled) { await stop(); return; }
    if (!room) { status.textContent = "Join the Jam first."; return; }
    window.LocalMusicWebAudio?.unlock(() => follow());
    enabled = true; button.textContent = "Stop speaker"; resync.hidden = false;
    status.textContent = "Connecting to the host…";
    keepScreenAwake();
    try {
      await tellServer(true);
      await readClock();
      if (!heartbeat) heartbeat = setInterval(() => {
        tellServer(true).catch(() => {});
        if (++heartbeatTicks % 2 === 0) readClock().catch(() => {});
      }, 15000);
      await follow();
    } catch (error) { await stop(); status.textContent = error.message || "Could not start speaker"; }
  });
  audio.addEventListener("error", () => { if (enabled) { failedUrl = activeUrl; status.textContent = "This stream could not play on this phone. Checking why…"; explainFailure(activeUrl, audio.error && audio.error.code); } });
  // Stream links are tied to the host phone's network address. A guest on mobile data, or reaching the web over IPv6, gets refused.
  async function explainFailure(url, code) {
    let hostIp = "";
    try { hostIp = new URL(url).searchParams.get("ip") || ""; } catch { }
    try {
      const mine = (await (await fetch("/api/search?mode=ip", { cache: "no-store" })).json()).ip || "";
      if (hostIp && mine && hostIp !== mine) {
        status.textContent = `This phone is on a different network than the host (${mine} vs ${hostIp}). Join the same Wi-Fi, and turn off mobile data and Private Relay or VPN, then reload.`;
        return;
      }
    } catch { }
    status.textContent = `This stream could not play on this phone${code ? ` (error ${code})` : ""}. Try the next song.`;
  }
  audio.addEventListener("waiting", () => { if (enabled) status.textContent = "Buffering…"; });
  audio.addEventListener("playing", () => { if (enabled) { status.textContent = "Playing in sync"; follow(); } });
  audio.addEventListener("canplay", follow);
  audio.addEventListener("loadedmetadata", follow);
  window.addEventListener("jam-state", event => { room = event.detail.room; snapshot = event.detail.data; follow(); });
  document.addEventListener("visibilitychange", () => { if (!document.hidden && enabled) { keepScreenAwake(); tellServer(true).catch(() => {}); readClock().then(follow); } });
  setInterval(() => {
    if (enabled && !document.hidden) follow();
    if (debug && enabled) {
      const engine = window.LocalMusicWebAudio, playback = snapshot && snapshot.playback;
      const mode = engine && playback && engine.handles(playback.audioUrl) ? "web audio" : "audio player";
      const gap = engine && playback && mode === "web audio" ? Math.round((engine.heard() - expected(playback)) * 1000) + " ms" : "-";
      wakeStatus.textContent = `${mode} | clock ${Math.round(offset)} ms | round trip ${Math.round(lastRtt)} ms | gap ${gap} | speed ${audio.playbackRate.toFixed(2)}`;
    }
  }, 500);
})();
