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
    if (Math.abs(error) > .45 && targetBuffered && now - lastSeek > 8000) return { seek: true, rate: 1 };
    if (Math.abs(error) > 3 && now - lastSeek > 12000) return { seek: true, rate: 1 };
    return { seek: false, rate: Math.abs(error) < .08 ? 1 : error > 0 ? .96 : 1.04 };
  };
  const api = { sample, phase, drift, rate, correction };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  else root.LocalMusicSpeakerSync = api;
})(globalThis);
