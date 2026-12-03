FROM node:24.22.1-alpine3.24@sha256:06d7adf3e0ef61a13f1d28682726366f97a15aa1888c934d3ecec86c33918b53
# Change the date to rebuild the upgrade layer when Alpine ships a security fix: a cached layer
# keeps the packages of its first build. The minimums below fail a build that missed the fix.
ARG SECURITY_REFRESH=2026-12-03
RUN apk upgrade --no-cache && \
    for minimum in busybox=1.37.0-r32 busybox-binsh=1.37.0-r32 ssl_client=1.37.0-r32 libcrypto3=3.5.10-r0 libssl3=3.5.10-r0; do \
      name="${minimum%%=*}"; installed="$(apk --no-network info -v -e "$name")"; installed="${installed#"$name"-}"; \
      test "$(apk version -t "$installed" "${minimum#*=}")" != "<" || { echo "$name $installed is older than ${minimum#*=}" >&2; exit 1; }; \
    done && \
    rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /opt/yarn-* && \
    rm -f /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack /usr/local/bin/yarn /usr/local/bin/yarnpkg /usr/local/bin/pnpm /usr/local/bin/pnpx
WORKDIR /observer
COPY proxy.js ./
COPY deployment-probe.cjs ./
EXPOSE 2375 9323
HEALTHCHECK --interval=30s --timeout=5s CMD node -e "require('http').get('http://127.0.0.1:2375/_ping', r=>process.exit(r.statusCode===200?0:1)).on('error',()=>process.exit(1))"
CMD ["node", "proxy.js"]
