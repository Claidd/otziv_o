# Preserve the reviewed C72 filesystem without the superseded executables.
FROM ghcr.io/claidd/otziv-security@sha256:180ed836e007086b4a368571b1312ed1ac503dc638a9c230d09b6d8f51f85681 AS reviewed

FROM scratch
COPY --from=reviewed --exclude=bin/prometheus --exclude=bin/promtool / /
COPY --from=reviewed /bin/prometheus /bin/prometheus
COPY --from=reviewed /bin/promtool /bin/promtool

LABEL io.prometheus.image.variant="busybox" \
      maintainer="The Prometheus Authors <prometheus-developers@googlegroups.com>" \
      org.opencontainers.image.authors="The Prometheus Authors" \
      org.opencontainers.image.description="The Prometheus monitoring system and time series database" \
      org.opencontainers.image.documentation="https://prometheus.io/docs" \
      org.opencontainers.image.licenses="Apache License 2.0" \
      org.opencontainers.image.revision="b273ae3adeb64ad630d65ef7f16440df95658410" \
      org.opencontainers.image.source="https://github.com/prometheus/prometheus" \
      org.opencontainers.image.title="Prometheus" \
      org.opencontainers.image.url="https://github.com/prometheus/prometheus" \
      org.opencontainers.image.vendor="Prometheus" \
      org.opencontainers.image.version="3.13.3-otziv.3" \
      com.otziv.compact.source="sha256:180ed836e007086b4a368571b1312ed1ac503dc638a9c230d09b6d8f51f85681"
ENV PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
WORKDIR /prometheus
VOLUME ["/prometheus"]
EXPOSE 9090
USER nobody
ENTRYPOINT ["/bin/prometheus"]
CMD ["--config.file=/etc/prometheus/prometheus.yml", "--storage.tsdb.path=/prometheus"]
