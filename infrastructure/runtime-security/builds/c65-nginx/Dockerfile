FROM ghcr.io/claidd/otziv-security@sha256:55e5b2dfa71bc889e854ef1b1f737afe155ab4f0244cc2bf4c5c517b1e1472f6
# Signed Alpine libxml2 fix; preserve the application and every unrelated package.
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /etc/nginx /usr/share/nginx /docker-entrypoint.sh /docker-entrypoint.d /usr/sbin/nginx /usr/lib/nginx/modules -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /etc/nginx /usr/share/nginx /docker-entrypoint.sh /docker-entrypoint.d /usr/sbin/nginx /usr/lib/nginx/modules -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    inventory > /tmp/c65.payload.before; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(libxml2)-[0-9]' > /tmp/c65.packages.before; \
    apk add --no-cache --repositories-file /dev/null \
      --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/main \
      --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/community libxml2=2.13.9-r5; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(libxml2)-[0-9]' > /tmp/c65.packages.after; \
    cmp /tmp/c65.packages.before /tmp/c65.packages.after; \
    inventory > /tmp/c65.payload.after; cmp /tmp/c65.payload.before /tmp/c65.payload.after; \
    rm /tmp/c65.payload.before /tmp/c65.payload.after /tmp/c65.packages.before /tmp/c65.packages.after
RUN set -eu; nginx -t; nginx -v; \
    printf '%s\n' 'load_module /usr/lib/nginx/modules/ngx_http_acme_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_http_geoip_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_stream_geoip_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_http_js_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_stream_js_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_http_xslt_filter_module.so;' \
      'events {}' 'http {}' 'stream {}' > /tmp/c65-modules.conf; \
    nginx -t -c /tmp/c65-modules.conf; rm /tmp/c65-modules.conf
LABEL com.otziv.security.c65="Official libxml2 fix; application and unrelated packages unchanged"
