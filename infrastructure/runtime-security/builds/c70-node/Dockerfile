FROM ghcr.io/claidd/otziv-security@sha256:6933e2e5fb16aac4950382628bf0650764de27ef6a1d679d306bf0c5056ee37d

# The development server executes Node directly. The C68 npm installation
# carries its own tar; remove the complete installation and both entry points.
RUN set -eu; set -o pipefail; \
    test "$(node --version)" = v24.22.1; \
    test "$(npm --version)" = 11.19.1; \
    test "$(node -p "require('/usr/local/lib/node_modules/npm/node_modules/tar/package.json').version")" = 7.5.22; \
    test "$(readlink -f /usr/local/bin/npm)" = /usr/local/lib/node_modules/npm/bin/npm-cli.js; \
    test "$(readlink -f /usr/local/bin/npx)" = /usr/local/lib/node_modules/npm/bin/npx-cli.js; \
    sha256sum /usr/local/bin/node > /tmp/c70-node.sha256; \
    apk info -v | LC_ALL=C sort > /tmp/c70-packages.before; \
    rm /usr/local/bin/npm /usr/local/bin/npx; \
    rm -r /usr/local/lib/node_modules/npm; \
    test ! -e /usr/local/lib/node_modules/npm; \
    if command -v npm || command -v npx; then exit 1; fi; \
    sha256sum -c /tmp/c70-node.sha256; \
    apk info -v | LC_ALL=C sort > /tmp/c70-packages.after; \
    cmp /tmp/c70-packages.before /tmp/c70-packages.after; \
    /bin/sh -c 'node -e "require(\"node:assert/strict\").equal(process.versions.node, \"24.22.1\")"'; \
    rm /tmp/c70-node.sha256 /tmp/c70-packages.before /tmp/c70-packages.after
LABEL com.otziv.security.c70="C70: development Node runtime without global npm or npx"
