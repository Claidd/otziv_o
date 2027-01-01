# Preserve the reviewed C72 filesystem without the superseded executables.
FROM ghcr.io/claidd/otziv-security@sha256:f71147941ccbd585408a45c96ca9000aa3547321a220cc7ace8ab32047653c9c AS reviewed

FROM scratch
COPY --from=reviewed --exclude=tempo --exclude=usr/bin/http-ready / /
COPY --from=reviewed /tempo /tempo
COPY --from=reviewed /usr/bin/http-ready /usr/bin/http-ready

LABEL org.opencontainers.image.revision="f0f3ed59197bfe9f54f3b0f8015ccca112f9e544" \
      org.opencontainers.image.source="https://github.com/grafana/tempo" \
      org.opencontainers.image.version="2.10.8-otziv.5" \
      com.otziv.compact.source="sha256:f71147941ccbd585408a45c96ca9000aa3547321a220cc7ace8ab32047653c9c"
ENV PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
    SSL_CERT_FILE="/etc/ssl/certs/ca-certificates.crt"
USER 10001:10001
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=12 \
  CMD ["/usr/bin/http-ready", "http://127.0.0.1:3200/ready"]
ENTRYPOINT ["/tempo"]
