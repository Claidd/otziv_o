FROM ghcr.io/claidd/otziv-security@sha256:71aa4a8ed8112fa32ba2aba2b5ffaefeca62b5ce8963852d9e96e6bba8993407
# Official Alpine 3.24 busybox 1.37.0-r32 (CVE-2026-140044) and OpenSSL 3.5.10-r0
# (CVE-2026-107494, CVE-2026-124709) updates; reject unrelated package and payload changes.
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /etc/nginx /usr/share/nginx /docker-entrypoint.sh /docker-entrypoint.d /usr/sbin/nginx /usr/lib/nginx/modules -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /etc/nginx /usr/share/nginx /docker-entrypoint.sh /docker-entrypoint.d /usr/sbin/nginx /usr/lib/nginx/modules -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r31'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r31'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r31'; \
    apk --no-network info -v -e libcrypto3 | grep -Fx 'libcrypto3-3.5.8-r0'; \
    apk --no-network info -v -e libssl3 | grep -Fx 'libssl3-3.5.8-r0'; \
    inventory > /tmp/c68.payload.before; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(busybox|busybox-binsh|ssl_client|libcrypto3|libssl3)-[0-9]' > /tmp/c68.packages.before; \
    apk add --no-cache --repositories-file /dev/null \
      --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/main \
      busybox=1.37.0-r32 busybox-binsh=1.37.0-r32 ssl_client=1.37.0-r32 libcrypto3=3.5.10-r0 libssl3=3.5.10-r0; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r32'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r32'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r32'; \
    apk --no-network info -v -e libcrypto3 | grep -Fx 'libcrypto3-3.5.10-r0'; \
    apk --no-network info -v -e libssl3 | grep -Fx 'libssl3-3.5.10-r0'; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(busybox|busybox-binsh|ssl_client|libcrypto3|libssl3)-[0-9]' > /tmp/c68.packages.after; \
    cmp /tmp/c68.packages.before /tmp/c68.packages.after; \
    inventory > /tmp/c68.payload.after; cmp /tmp/c68.payload.before /tmp/c68.payload.after; \
    rm /tmp/c68.payload.before /tmp/c68.payload.after /tmp/c68.packages.before /tmp/c68.packages.after
RUN set -eu; nginx -t; nginx -v; \
    printf '%s\n' 'load_module /usr/lib/nginx/modules/ngx_http_acme_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_http_geoip_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_stream_geoip_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_http_js_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_stream_js_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_http_xslt_filter_module.so;' \
      'events {}' 'http {}' 'stream {}' > /tmp/c68-modules.conf; \
    nginx -t -c /tmp/c68-modules.conf; rm /tmp/c68-modules.conf
LABEL com.otziv.security.c68="C68: official Alpine busybox and OpenSSL security packages; application and unrelated packages unchanged"
