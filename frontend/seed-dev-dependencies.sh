#!/bin/sh
set -eu

# /deps is the named development volume, shared with the Angular server.
mountpoint -q /deps
cd /deps
if cmp -s /opt/frontend/dependencies.sha256 .otziv-dependencies.sha256; then
    exit 0
fi

# Remove the previous marker first. An interrupted copy is retried on next startup.
rm -f .otziv-dependencies.sha256
find . -mindepth 1 -maxdepth 1 -exec rm -rf -- {} +
cp -R /opt/frontend/node_modules/. .
cp /opt/frontend/dependencies.sha256 .otziv-dependencies.sha256
