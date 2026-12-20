FROM node:22.23.4-trixie-slim@sha256:8eb619e402eaede1748a3c8173bffab391592812e85136452f781741c7242ddf

# Identical browser layer in both images; provenance: runtime-security/proofs/chrome153.
RUN printf 'Acquire::Retries "1"; Acquire::http::Timeout "20"; Acquire::https::Timeout "20"; Acquire::ForceIPv4 "true";\n' > /etc/apt/apt.conf.d/80-bounded-network && \
    test "$(dpkg --print-architecture)" = amd64 && \
    apt-get update && apt-get upgrade -y && apt-get install -y --no-install-recommends curl ca-certificates fonts-liberation fonts-dejavu openssl libexpat1 libbrotli1=1.1.0-2+deb13u1 libzstd1=1.5.7+dfsg-1+deb13u1 && \
    test "$(dpkg-query -W -f='${Version}' libbrotli1)" = '1.1.0-2+deb13u1' && \
    test "$(dpkg-query -W -f='${Version}' libzstd1)" = '1.5.7+dfsg-1+deb13u1' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' curl)" ge '8.14.1-2+deb13u7' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libcurl4t64)" ge '8.14.1-2+deb13u7' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libexpat1)" ge '2.9.0-1~deb13u1' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' apt)" ge '3.0.4' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libapt-pkg7.0)" ge '3.0.4' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' zlib1g)" ge '1:1.3.dfsg+really1.3.1-1+deb13u1' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libkrb5-3)" ge '1.21.3-5+deb13u2' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libgssapi-krb5-2)" ge '1.21.3-5+deb13u2' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libk5crypto3)" ge '1.21.3-5+deb13u2' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libkrb5support0)" ge '1.21.3-5+deb13u2' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' openssl)" ge '3.5.10-1~deb13u1' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libssl3t64)" ge '3.5.10-1~deb13u1' && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' openssl-provider-legacy)" ge '3.5.10-1~deb13u1' && \
    curl --fail --location --retry 3 --connect-timeout 20 --max-time 300 'https://dl.google.com/linux/chrome/deb/pool/main/g/google-chrome-stable/google-chrome-stable_153.0.8010.36-1_amd64.deb' --output /tmp/chrome.deb && \
    printf '%s  /tmp/chrome.deb\n' '9bb44e33031c2f2857cf36b4343051a12f93058e4b781e3c76313df87f6c8d32' | sha256sum --check --strict && \
    apt-get install -y --no-install-recommends /tmp/chrome.deb && \
    for package in login.defs passwd; do \
        dpkg --compare-versions "$(dpkg-query -W -f='${Version}' "$package")" ge '1:4.17.5-0+deb13u1' || exit 1; \
    done && \
    for package in libc6 libc-bin; do \
        dpkg --compare-versions "$(dpkg-query -W -f='${Version}' "$package")" ge '2.41-12+deb13u6' || exit 1; \
    done && \
    for package in libdbus-1-3 dbus dbus-bin dbus-daemon dbus-session-bus-common dbus-system-bus-common dbus-user-session; do \
        dpkg --compare-versions "$(dpkg-query -W -f='${Version}' "$package")" ge '1.16.6-0+deb13u1' || exit 1; \
    done && \
    test "$(dpkg-query -W -f='${Version}' google-chrome-stable)" = "153.0.8010.36-1" && \
    /usr/bin/google-chrome-stable --version | grep -Fx "Google Chrome 153.0.8010.36 " && \
    rm /tmp/chrome.deb && apt-get clean && rm -rf /var/lib/apt/lists/*

ENV OTZIV_BROWSER_VERSION=153.0.8010.36
ENV NODE_ENV=production \
    PORT=3097 \
    PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 \
    CHROMIUM_EXECUTABLE_PATH=/usr/bin/google-chrome-stable \
    HOME=/tmp/worker-home \
    XDG_CACHE_HOME=/tmp/otziv-cache \
    TESSERACT_CACHE_PATH=/tmp/tesseract-cache

WORKDIR /app

COPY package*.json ./
RUN npm ci --omit=dev && npm cache clean --force && \
    mkdir -p "$HOME" "$XDG_CACHE_HOME" "$TESSERACT_CACHE_PATH" && \
    chown -R node:node /app "$HOME" "$XDG_CACHE_HOME" "$TESSERACT_CACHE_PATH"

COPY --chown=node:node src ./src
COPY --chown=node:node README.md ./

# Installation tools are build-only; runtime entrypoints and probes invoke node directly.
RUN rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /opt/yarn-* && \
    rm -f /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack /usr/local/bin/yarn /usr/local/bin/yarnpkg /usr/local/bin/pnpm /usr/local/bin/pnpx

USER node

# Build-time contract for the paths Chromium/Tesseract need at runtime.
RUN node -e "const fs=require('fs'); for (const p of [process.env.HOME, process.env.XDG_CACHE_HOME, process.env.TESSERACT_CACHE_PATH]) fs.accessSync(p, fs.constants.W_OK); fs.accessSync(process.env.CHROMIUM_EXECUTABLE_PATH, fs.constants.X_OK)"

EXPOSE 3097

HEALTHCHECK --interval=30s --timeout=5s --retries=3 --start-period=20s \
  CMD node -e "require('http').get('http://127.0.0.1:' + (process.env.PORT || 3097) + '/health', r => process.exit(r.statusCode === 200 ? 0 : 1)).on('error', () => process.exit(1))"

# Verify the vendor package includes the real helper, independently of its name.
RUN test -x /opt/google/chrome/chrome-sandbox && \
    test "$(stat -c '%u:%g:%a' /opt/google/chrome/chrome-sandbox)" = "0:0:4755"

CMD ["node", "src/index.js"]
