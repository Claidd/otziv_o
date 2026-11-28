# Preserve the accepted C58 PostgreSQL 17.12 runtime; overlay only authenticated Debian zstd packages.
FROM ghcr.io/claidd/otziv-security@sha256:b3eb812fca1c3e2d09a033f0059a5b8b66bf3d6567c5ad09d12c4e4d7bd4a21c AS parent
FROM node:22-trixie-slim@sha256:7b8a0c89c54499bee567618f96578e1a12a800f062fbdbfd1fb6a443fa6f6284 AS packages
WORKDIR /refresh/debs
ADD --checksum=sha256:23a6f8a774d5dceda5f759b4ecdcdd652dfbefbf8271912e6a7ab0ee3250dc75 \
    https://deb.debian.org/debian-security/pool/updates/main/libz/libzstd/libzstd1_1.5.7+dfsg-1+deb13u1_amd64.deb /refresh/debs/libzstd1.deb
ADD --checksum=sha256:eec2690bbe69b317ae9adda028e87e44b60e11b39aeca44b83e325a765cc4a0a \
    https://deb.debian.org/debian-security/pool/updates/main/libz/libzstd/zstd_1.5.7+dfsg-1+deb13u1_amd64.deb /refresh/debs/zstd.deb
COPY --from=parent /var/lib/dpkg/status /refresh/status
COPY update-status.mjs /refresh/update-status.mjs
RUN --network=none mkdir -p /refresh/root/var/lib/dpkg/info && node /refresh/update-status.mjs
FROM parent
COPY --from=packages /refresh/root/ /
LABEL com.otziv.security.proof="postgres-c64-zstd-deb13u1" otziv.zstd="1.5.7+dfsg-1+deb13u1"
RUN --network=none test "$(postgres --version)" = 'postgres (PostgreSQL) 17.12'
