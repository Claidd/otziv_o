FROM node:22.23.4-bookworm-slim@sha256:de170b39439eb0e5a3444ad7d60b015614a381e10fecae2e30ec9e735122f38d
# Refresh the apt layer for the December login and passwd security updates.
ARG SECURITY_REFRESH=2026-12-20
RUN test "$SECURITY_REFRESH" = 2026-12-20 && apt-get update && apt-get upgrade -y && apt-get clean && rm -rf /var/lib/apt/lists/* && \
    rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /opt/yarn-* && \
    rm -f /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack /usr/local/bin/yarn /usr/local/bin/yarnpkg /usr/local/bin/pnpm /usr/local/bin/pnpx && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libpcre2-8-0)" ge 10.42-1+deb12u2 && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' perl-base)" ge 5.36.0-7+deb12u4 && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' apt)" ge 2.6.2 && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libapt-pkg6.0)" ge 2.6.2 && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' zlib1g)" ge 1:1.2.13.dfsg-1+deb12u1 && \
    for package in login passwd; do \
        dpkg --compare-versions "$(dpkg-query -W -f='${Version}' "$package")" ge '1:4.13.1+dfsg1-0+deb12u1' || exit 1; \
    done && \
    for package in libc6 libc-bin; do \
        dpkg --compare-versions "$(dpkg-query -W -f='${Version}' "$package")" ge '2.36-9+deb12u15' || exit 1; \
    done && \
    dpkg --compare-versions "$(dpkg-query -W -f='${Version}' bsdutils)" ge '1:2.38.1-5+deb12u4' && \
    for package in libblkid1 libmount1 libsmartcols1 libuuid1 mount util-linux util-linux-extra; do \
        dpkg --compare-versions "$(dpkg-query -W -f='${Version}' "$package")" ge '2.38.1-5+deb12u4' || exit 1; \
    done
WORKDIR /monitor
COPY --chown=node:node publisher.mjs collect.mjs watch.mjs export-signals.mjs ./
USER node
EXPOSE 9444
CMD ["node", "publisher.mjs", "/config/publisher.json"]
