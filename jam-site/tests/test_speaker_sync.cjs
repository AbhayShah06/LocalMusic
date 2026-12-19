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
const near=(a,b)=>assert.ok(Math.abs(a-b)<1e-9,`${a} vs ${b}`);
assert.deepEqual(sync.correction(2, 2.02, 4, false, 20000, 0), { seek: false, rate: 1 });
assert.deepEqual(sync.correction(2, 5.1, 2, false, 20000, 0), { seek: false, rate: 1 });
assert.deepEqual(sync.correction(2, 2.2, 4, true, 21000, 0), { seek: false, rate: 1 });
assert.deepEqual(sync.correction(2, 3.2, 4, false, 20000, 0, true), { seek: true, rate: 1 });
assert.equal(sync.correction(2, 3.2, 4, false, 20000, 0, false).seek, false);
assert.deepEqual(sync.correction(2, 4.5, 4, false, 20000, 0, false), { seek: true, rate: 1 });
assert.equal(sync.correction(2, 3.2, 4, false, 21000, 20000, true).seek, false);
near(sync.correction(2, 2.25, 4, false, 20000, 0).rate, 1.05);
near(sync.correction(2.25, 2, 4, false, 20000, 0).rate, .95);
near(sync.correction(2, 2.1, 4, false, 20000, 0).rate, 1 + Math.sqrt(.1) * .1);
assert.deepEqual(sync.correction(2, 2.07, 4, false, 20000, 0), { seek: false, rate: 1 });
assert.equal(sync.correction(2, 2.9, 4, false, 20000, 0, false).rate <= 1.05, true);


// Scheduled playback math
assert.equal(sync.expectedSeconds({ playing: true, positionMs: 10000, positionUpdatedAt: 5000 }, 5500), 10.5);
assert.equal(sync.expectedSeconds({ playing: false, positionMs: 10000, positionUpdatedAt: 5000 }, 9000), 10);
assert.equal(sync.expectedSeconds({ playing: true, positionMs: 10000, positionUpdatedAt: 6000 }, 5000), 10);
assert.deepEqual(sync.realign(10, 10.03, 5000, 0, 0), { restart: false, strikes: 0 });
assert.deepEqual(sync.realign(10, 10.2, 5000, 0, 0), { restart: false, strikes: 1 });
assert.deepEqual(sync.realign(10, 10.2, 5000, 0, 1), { restart: true, strikes: 0 });
assert.deepEqual(sync.realign(10, 10.2, 1000, 0, 1), { restart: false, strikes: 1 });
assert.deepEqual(sync.realign(10, 10.04, 5000, 0, 1), { restart: false, strikes: 0 });
console.log("Scheduled playback math passed");
