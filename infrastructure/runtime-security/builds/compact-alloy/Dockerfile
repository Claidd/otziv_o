# Copy the visible files from the reviewed image, discarding old binary layers.
FROM ghcr.io/claidd/otziv-security@sha256:35c84066c65a3c7fc85d2c68d61524aaabef36a431d315b9cf98620d7d311094 AS reviewed

FROM scratch
# /bin is a symlink to /usr/bin. Preserve the link and copy the binary once.
COPY --from=reviewed --exclude=usr/bin/alloy / /
COPY --from=reviewed /usr/bin/alloy /usr/bin/alloy

LABEL org.opencontainers.image.source="https://github.com/grafana/alloy" \
      org.opencontainers.image.revision="becfd489a7bb459c0496893b555fb87a003296b1" \
      org.opencontainers.image.version="1.19.2-otziv.4" \
      com.otziv.security.proof="alloy-daemon-c72" \
      com.otziv.compact.source="sha256:35c84066c65a3c7fc85d2c68d61524aaabef36a431d315b9cf98620d7d311094"
ENV PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
    ALLOY_DEPLOY_MODE="docker"
ENTRYPOINT ["/bin/alloy"]
CMD ["run", "/etc/alloy/config.alloy", "--storage.path=/var/lib/alloy/data"]
