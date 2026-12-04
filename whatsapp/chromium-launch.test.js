"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");

const { LIFECYCLE_OWNED_SIGNAL_OPTIONS } = require("./chromium-launch");

const signalListeners = () => ["SIGINT", "SIGTERM"].map(signal => process.listenerCount(signal));
const idleChild = ["-e", "setInterval(() => {}, 1000)"];

test("the gateway lifecycle, not Puppeteer, owns SIGINT and SIGTERM", () => {
  assert.deepEqual({ ...LIFECYCLE_OWNED_SIGNAL_OPTIONS }, { handleSIGINT: false, handleSIGTERM: false });
  assert.ok(Object.isFrozen(LIFECYCLE_OWNED_SIGNAL_OPTIONS));
});

test("the local WhatsApp client launches Chrome with the lifecycle-owned signal options", () => {
  const source = fs.readFileSync(path.join(__dirname, "index.js"), "utf8");
  const local = source.slice(source.indexOf("removeStaleChromiumLocks(AUTH_PATH"));
  const options = local.slice(local.indexOf("puppeteer: {"), local.indexOf("args: launchArgs"));
  assert.match(options, /executablePath: CHROMIUM_PATH,/);
  assert.match(options, /\.\.\.LIFECYCLE_OWNED_SIGNAL_OPTIONS,/);
  assert.match(source, /process\.on\("SIGTERM", \(\) => \{\s*void shutdown\("SIGTERM"\);/);
  assert.match(source, /process\.on\("SIGINT", \(\) => \{\s*void shutdown\("SIGINT"\);/);
});

test("Puppeteer adds no SIGINT or SIGTERM handler with these options, unlike its default", async () => {
  const { launch } = await import("@puppeteer/browsers");
  const before = signalListeners();
  const owned = launch({ executablePath: process.execPath, args: idleChild, ...LIFECYCLE_OWNED_SIGNAL_OPTIONS });
  try {
    assert.deepEqual(signalListeners(), before);
  } finally {
    await owned.close();
  }
  // Control: the default would kill Chrome (SIGTERM) or exit the process (SIGINT) before the drain.
  const defaulted = launch({ executablePath: process.execPath, args: idleChild });
  try {
    assert.deepEqual(signalListeners(), before.map(count => count + 1));
  } finally {
    await defaulted.close();
  }
  assert.deepEqual(signalListeners(), before);
});
