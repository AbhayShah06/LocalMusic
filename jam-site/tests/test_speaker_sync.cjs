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
assert.deepEqual(sync.correction(2, 5, 2, false, 20000, 0), { seek: false, rate: 1 });
assert.deepEqual(sync.correction(2, 5.1, 4, false, 20000, 0), { seek: true, rate: 1 });
assert.deepEqual(sync.correction(2, 5.1, 4, false, 21000, 20000), { seek: false, rate: 1.04 });
assert.deepEqual(sync.correction(2, 2.2, 4, true, 21000, 0), { seek: false, rate: 1 });
assert.deepEqual(sync.correction(2, 2.6, 4, false, 20000, 0, true), { seek: true, rate: 1 });
assert.deepEqual(sync.correction(2, 2.6, 4, false, 20000, 0, false), { seek: false, rate: 1.04 });
console.log("Speaker clock math passed");
