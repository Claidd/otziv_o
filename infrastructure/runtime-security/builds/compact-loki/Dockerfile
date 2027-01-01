# Preserve the reviewed C72 filesystem without the superseded executables.
FROM ghcr.io/claidd/otziv-security@sha256:84a800603bb06f66834f0a340ec396a5e646703f8894a9604a787f5b1a0031bc AS reviewed

FROM scratch
COPY --from=reviewed --exclude=usr/bin/loki --exclude=usr/bin/http-ready / /
COPY --from=reviewed /usr/bin/loki /usr/bin/loki
COPY --from=reviewed /usr/bin/http-ready /usr/bin/http-ready

LABEL org.opencontainers.image.revision="7a40404f32b3e6464c9cfc6cc7dd75a40f3931da" \
      org.opencontainers.image.source="https://github.com/grafana/loki" \
      org.opencontainers.image.version="3.7.7-otziv.4" \
      com.otziv.compact.source="sha256:84a800603bb06f66834f0a340ec396a5e646703f8894a9604a787f5b1a0031bc"
ENV PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
    SSL_CERT_FILE="/etc/ssl/certs/ca-certificates.crt"
EXPOSE 3100
USER 10001
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=12 \
  CMD ["/usr/bin/http-ready", "http://127.0.0.1:3100/ready"]
ENTRYPOINT ["/usr/bin/loki"]
CMD ["-config.file=/etc/loki/local-config.yaml"]
