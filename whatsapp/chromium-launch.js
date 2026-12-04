"use strict";

const BASE_CHROMIUM_LAUNCH_ARGS = Object.freeze([
  "--disable-dev-shm-usage",
  "--disable-gpu",
  "--no-first-run",
  "--disable-extensions",
]);

// The gateway's own SIGINT/SIGTERM handlers stop admission, drain work and then close
// the browser through the client lifecycle. Puppeteer's defaults kill Chrome on SIGTERM
// and exit the process on SIGINT at once, racing that drain: in-flight sends lose their
// browser, and a Chrome killed during initialize() can leave the client start pending
// until the drain deadline, so a requested stop exits 1.
const LIFECYCLE_OWNED_SIGNAL_OPTIONS = Object.freeze({
  handleSIGINT: false,
  handleSIGTERM: false,
});

function chromiumLaunchArgs(proxyServer) {
  const args = [...BASE_CHROMIUM_LAUNCH_ARGS];
  if (proxyServer) {
    args.push(`--proxy-server=${proxyServer}`);
  }
  return args;
}

module.exports = {
  BASE_CHROMIUM_LAUNCH_ARGS,
  LIFECYCLE_OWNED_SIGNAL_OPTIONS,
  chromiumLaunchArgs,
};
