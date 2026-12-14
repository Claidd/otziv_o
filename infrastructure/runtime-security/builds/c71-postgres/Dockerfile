FROM ghcr.io/claidd/otziv-security@sha256:3a51c7d58720b58dd13c5c6a456d4a48eceb2141a823aaddf3f5f1cff9e7a002 AS parent
FROM node:22-trixie-slim@sha256:7b8a0c89c54499bee567618f96578e1a12a800f062fbdbfd1fb6a443fa6f6284 AS packages
WORKDIR /refresh/debs
ADD --checksum=sha256:dd40c7d860e114b554160c0c2834b91dd2d8f01d0ed20c7c429621aee15dd3b0 \
    https://deb.debian.org/debian-security/pool/updates/main/g/glibc/libc-bin_2.41-12+deb13u6_amd64.deb /refresh/debs/libc-bin.deb
ADD --checksum=sha256:e9bb3497fa0def62266ef6300d07ce830ef52d52922352723417d3719ef87f0e \
    https://deb.debian.org/debian-security/pool/updates/main/g/glibc/libc6_2.41-12+deb13u6_amd64.deb /refresh/debs/libc6.deb
ADD --checksum=sha256:4348b8371d4022cc7a953d7e31cd53cacd9f947831a176c99ef3e93aa5bb6050 \
    https://deb.debian.org/debian-security/pool/updates/main/g/glibc/locales_2.41-12+deb13u6_all.deb /refresh/debs/locales.deb
COPY --from=parent /var/lib/dpkg/status /refresh/status
COPY --from=parent /etc/ /refresh/parent-conffiles/etc/
COPY update-status.mjs /refresh/update-status.mjs
RUN --network=none mkdir -p /refresh/root/var/lib/dpkg/info && node /refresh/update-status.mjs
FROM parent
COPY --from=packages /refresh/root/ /
LABEL com.otziv.security.proof="postgres-c71-glibc-deb13u6" otziv.glibc="2.41-12+deb13u6"
RUN --network=none test "$(postgres --version)" = 'postgres (PostgreSQL) 17.12'
