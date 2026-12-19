/* Scheduled playback through Web Audio. The whole song is downloaded and decoded, then started at a precise
   moment on the synchronized clock. Any failure here leaves the page on its normal audio player. */
(function (root) {
  const AudioContextClass = root.AudioContext || root.webkitAudioContext;
  const relayed = url => /\/api\/rooms\/[A-Z0-9]+\/audio\/[0-9a-f]+$/i.test(String(url || ""));
  const failed = new Set(), buffers = new Map(), loading = new Map();
  let ctx = null, source = null, gain = null, url = "", startedAt = 0, startOffset = 0, lastRestart = 0, strikes = 0, last = null, onChange = () => {};

  const supported = () => !!AudioContextClass && typeof fetch === "function";
  const handles = target => supported() && relayed(target) && !failed.has(target);
  const latency = () => ctx ? (Number(ctx.outputLatency) || 0) + (Number(ctx.baseLatency) || 0) : 0;

  // Must run inside the tap that turns the speaker on, or iPhone keeps the context silent.
  function unlock(changed) {
    if (!supported()) return;
    onChange = changed || onChange;
    try { if (navigator.audioSession) navigator.audioSession.type = "playback"; } catch { }
    if (!ctx) {
      ctx = new AudioContextClass();
      gain = ctx.createGain(); gain.connect(ctx.destination);
      ctx.addEventListener?.("statechange", () => onChange());
    }
    ctx.resume?.().catch(() => { });
    try { const tick = ctx.createBufferSource(); tick.buffer = ctx.createBuffer(1, 1, 22050); tick.connect(ctx.destination); tick.start(0); } catch { }
  }

  function decode(bytes) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error("decode timed out")), 20000);
      const done = value => { clearTimeout(timer); resolve(value); };
      const fail = error => { clearTimeout(timer); reject(error || new Error("decode failed")); };
      try { const result = ctx.decodeAudioData(bytes, done, fail); if (result && result.then) result.then(done, fail); } catch (error) { fail(error); }
    });
  }
  function load(target) {
    if (buffers.has(target)) return Promise.resolve(buffers.get(target));
    if (loading.has(target)) return loading.get(target);
    const job = (async () => {
      const response = await fetch(target, { cache: "force-cache" });
      if (!response.ok) throw new Error("download failed (" + response.status + ")");
      const decoded = await decode(await response.arrayBuffer());
      buffers.set(target, decoded);
      // One song in memory is enough for a 5-minute song; keep at most two so a skip back is quick.
      while (buffers.size > 2) buffers.delete(buffers.keys().next().value);
      return decoded;
    })();
    loading.set(target, job);
    const clear = () => loading.delete(target);
    job.then(clear, clear);
    return job;
  }

  function halt() {
    if (!source) return;
    const old = source, oldGain = gain;
    source = null;
    try { const t = ctx.currentTime; oldGain.gain.cancelScheduledValues(t); oldGain.gain.setTargetAtTime(0, t, .004); old.stop(t + .03); } catch { }
    gain = ctx.createGain(); gain.connect(ctx.destination);
  }
  function begin(buffer, playback, serverNow) {
    const lead = .08;
    const position = root.LocalMusicSpeakerSync.expectedSeconds(playback, serverNow() + (lead + latency()) * 1000);
    if (position >= buffer.duration - .05) { halt(); return; }
    halt();
    const when = ctx.currentTime + lead;
    const next = ctx.createBufferSource();
    next.buffer = buffer; next.connect(gain);
    gain.gain.setValueAtTime(0, when); gain.gain.linearRampToValueAtTime(1, when + .01);
    next.start(when, position);
    source = next; startedAt = when; startOffset = position; lastRestart = Date.now(); strikes = 0;
  }
  function heard() { return source ? startOffset + (ctx.currentTime - startedAt - latency()) : 0; }

  // Called on every state change and every 500 ms. Returns a status word for the page to show.
  function follow(playback, serverNow) {
    const target = playback.audioUrl;
    last = { playback, serverNow };
    if (!ctx) return "locked";
    if (target !== url) { halt(); url = target; strikes = 0; }
    const buffer = buffers.get(target);
    if (!buffer) {
      if (!loading.has(target)) load(target).then(() => onChange(), error => { failed.add(target); console.warn("Scheduled playback unavailable:", error); onChange(); });
      return "loading";
    }
    if (!playback.playing) { halt(); return "paused"; }
    if (ctx.state !== "running") { ctx.resume?.().catch(() => { }); return "locked"; }
    const sync = root.LocalMusicSpeakerSync;
    if (!source) { begin(buffer, playback, serverNow); return "playing"; }
    const expected = sync.expectedSeconds(playback, serverNow());
    if (expected >= buffer.duration) { halt(); return "playing"; }
    const plan = sync.realign(heard(), expected, Date.now(), lastRestart, strikes);
    strikes = plan.strikes;
    if (plan.restart) begin(buffer, playback, serverNow);
    return "playing";
  }
  // Restart this phone's audio at the host's current spot, right now.
  function restart() {
    if (!ctx || !last) return false;
    const buffer = buffers.get(last.playback.audioUrl);
    if (!buffer || !last.playback.playing || ctx.state !== "running") return false;
    begin(buffer, last.playback, last.serverNow);
    return true;
  }
  function stop() { if (ctx) { halt(); } url = ""; strikes = 0; }

  root.LocalMusicWebAudio = { supported, handles, unlock, follow, restart, stop, heard, failed, state: () => ctx ? ctx.state : "none" };
})(globalThis);
