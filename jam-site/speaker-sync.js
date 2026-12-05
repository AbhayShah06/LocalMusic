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
  const api = { sample, phase, drift, rate };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  else root.LocalMusicSpeakerSync = api;
})(globalThis);
