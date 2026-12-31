# Use the reviewed filesystem as the input. Do not inherit its superseded layers.
FROM ghcr.io/claidd/otziv-security@sha256:7cc537a7d527c877a2deb450127fa41961b47d13cec443a78e3937d94118502a AS reviewed

FROM scratch
# Keep static assets reusable when only the executables change.
COPY --from=reviewed --exclude=usr/share/grafana/public/* --exclude=usr/share/grafana/bin/* / /
COPY --from=reviewed /usr/share/grafana/public/ /usr/share/grafana/public/
COPY --from=reviewed /usr/share/grafana/bin/ /usr/share/grafana/bin/

LABEL org.opencontainers.image.source="https://github.com/grafana/grafana" \
      org.opencontainers.image.revision="81407c71e96e8351b4600164c1b4d30c8baf41d6" \
      org.opencontainers.image.version="12.4.10+otziv.7" \
      com.otziv.compact.source="sha256:7cc537a7d527c877a2deb450127fa41961b47d13cec443a78e3937d94118502a"
ENV PATH="/usr/share/grafana/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
    GF_PATHS_CONFIG="/etc/grafana/grafana.ini" \
    GF_PATHS_DATA="/var/lib/grafana" \
    GF_PATHS_HOME="/usr/share/grafana" \
    GF_PATHS_LOGS="/var/log/grafana" \
    GF_PATHS_PLUGINS="/var/lib/grafana/plugins" \
    GF_PATHS_PROVISIONING="/etc/grafana/provisioning"
WORKDIR /usr/share/grafana
EXPOSE 3000
USER 472
ENTRYPOINT ["/run.sh"]
