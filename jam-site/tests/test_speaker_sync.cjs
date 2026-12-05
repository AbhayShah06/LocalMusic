const assert = require("node:assert/strict");
const sync = require("../speaker-sync.js");

const clock = sync.sample(1000, 1100, 1102, 1002);
assert.equal(clock.offset, 100);
assert.equal(clock.rtt, 0);
assert.ok(Math.abs(sync.phase(4000, 100, 1000, 0, 8) - 3.1) < .0001);
assert.ok(Math.abs(sync.phase(4000, 100, 1000, 200, 8) - 2.9) < .0001);
assert.ok(Math.abs(sync.drift(.04, 7.96, 8) - .08) < .0001);
assert.equal(sync.rate(.02), 1);
assert.equal(sync.rate(.08), .98);
assert.equal(sync.rate(-.08), 1.02);
console.log("Speaker clock math passed");
