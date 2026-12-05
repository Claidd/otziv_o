# Preserve the accepted C64 PostgreSQL 17.12 runtime; overlay only authenticated Debian OpenSSL packages.
FROM ghcr.io/claidd/otziv-security@sha256:424d740556e05b53387471e87ce10c8e11399bef1b2f97aad294dd9c955a9052 AS parent
FROM node:22-trixie-slim@sha256:7b8a0c89c54499bee567618f96578e1a12a800f062fbdbfd1fb6a443fa6f6284 AS packages
WORKDIR /refresh/debs
ADD --checksum=sha256:0637cf06d62cb22ef7b285b2e9b43a2ad6c27efcd6cc477e4b17115ded573031 \
    https://deb.debian.org/debian-security/pool/updates/main/o/openssl/libssl3t64_3.5.10-1~deb13u1_amd64.deb /refresh/debs/libssl3t64.deb
ADD --checksum=sha256:15c713d20c7a6793d71cd1fc701410d4dd263ca4dd993361387dce1d48bb0bda \
    https://deb.debian.org/debian-security/pool/updates/main/o/openssl/openssl-provider-legacy_3.5.10-1~deb13u1_amd64.deb /refresh/debs/openssl-provider-legacy.deb
ADD --checksum=sha256:e525d011b6f9911b831260b9204e421c0fc1c3bf007b0070d4928ee7f7f4b890 \
    https://deb.debian.org/debian-security/pool/updates/main/o/openssl/openssl_3.5.10-1~deb13u1_amd64.deb /refresh/debs/openssl.deb
COPY --from=parent /var/lib/dpkg/status /refresh/status
COPY --from=parent /etc/ssl/openssl.cnf /refresh/parent-conffiles/etc/ssl/openssl.cnf
COPY update-status.mjs /refresh/update-status.mjs
RUN --network=none mkdir -p /refresh/root/var/lib/dpkg/info && node /refresh/update-status.mjs
FROM parent
COPY --from=packages /refresh/root/ /
LABEL com.otziv.security.proof="postgres-c69-openssl-deb13u1" otziv.openssl="3.5.10-1~deb13u1"
RUN --network=none test "$(postgres --version)" = 'postgres (PostgreSQL) 17.12'
