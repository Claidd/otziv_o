FROM node:22.23.4-bookworm-slim@sha256:de170b39439eb0e5a3444ad7d60b015614a381e10fecae2e30ec9e735122f38d
# Refresh the existing OS-upgrade layer after the November security updates;
# an unchanged application source must not reuse an older cached package index.
# 2026-11-29: zlib1g 1:1.2.13.dfsg-1+deb12u1 fixes CVE-2026-85091 (HIGH), which blocked the main image gate.
ARG SECURITY_REFRESH=2026-11-29
RUN test "$SECURITY_REFRESH" = 2026-11-29 && apt-get update && apt-get upgrade -y && apt-get clean && rm -rf /var/lib/apt/lists/* && \
    rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /opt/yarn-* && \
    rm -f /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack /usr/local/bin/yarn /usr/local/bin/yarnpkg /usr/local/bin/pnpm /usr/local/bin/pnpx && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libpcre2-8-0)" ge 10.42-1+deb12u2 && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' perl-base)" ge 5.36.0-7+deb12u4 && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' apt)" ge 2.6.2 && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libapt-pkg6.0)" ge 2.6.2 && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' zlib1g)" ge 1:1.2.13.dfsg-1+deb12u1
WORKDIR /monitor
COPY --chown=node:node publisher.mjs collect.mjs watch.mjs export-signals.mjs ./
USER node
EXPOSE 9444
CMD ["node", "publisher.mjs", "/config/publisher.json"]
