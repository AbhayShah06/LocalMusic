/* Shared clock math for the opt-in speaker test. No network or player side effects. */
(function (root) {
  const sample = (before, received, sent, after) => ({
    rtt: Math.max(0, after - before - (sent - received)),
    offset: ((received - before) + (sent - after)) / 2
  });
  const phase = (localNow, offsetMs, startAt, delayMs, durationSeconds) => {
    const elapsed = (localNow + offsetMs - startAt - delayMs) / 1000;
    return ((elapsed % durationSeconds) + durationSeconds) % durationSeconds;
  };
  const drift = (actual, expected, durationSeconds) => {
    let value = actual - expected;
    if (value > durationSeconds / 2) value -= durationSeconds;
    if (value < -durationSeconds / 2) value += durationSeconds;
    return value;
  };
  const rate = error => Math.abs(error) <= .035 ? 1 : error > 0 ? .98 : 1.02;
  // Seeking a remote stream on every clock tick discards its buffer. Only a
  // large discontinuity merits a seek; smaller drift is corrected gradually.
  const correction = (actual, expected, readyState, seeking, now, lastSeek, targetBuffered = false) => {
    const error = actual - expected;
    if (readyState < 3 || seeking) return { seek: false, rate: 1 };
    const size = Math.abs(error);
    // Seek only for a big gap (1 s if already buffered, 2 s otherwise), at most once per 3 s.
    if (size > (targetBuffered ? 1 : 2) && now - lastSeek > 3000) return { seek: true, rate: 1 };
    // Every rate change is audible on iPhone, so small gaps (under 80 ms) are left alone.
    if (size < .08) return { seek: false, rate: 1 };
    // Ease back toward the host: the bigger the gap, the harder the nudge, within 5%.
    const nudge = Math.min(.05, Math.sqrt(size) * .1);
    return { seek: false, rate: error > 0 ? 1 - nudge : 1 + nudge };
  };
  const api = { sample, phase, drift, rate, correction };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  else root.LocalMusicSpeakerSync = api;
})(globalThis);
