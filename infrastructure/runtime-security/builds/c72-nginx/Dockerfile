FROM ghcr.io/claidd/otziv-security@sha256:01d29a3f9ed8eb37a09de7738ee82b776d792b1c9c65288b4e4d98d042dd627c
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /etc/nginx /usr/share/nginx /docker-entrypoint.sh /docker-entrypoint.d /usr/sbin/nginx /usr/lib/nginx/modules -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /etc/nginx /usr/share/nginx /docker-entrypoint.sh /docker-entrypoint.d /usr/sbin/nginx /usr/lib/nginx/modules -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    packages() { apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(busybox|busybox-binsh|ssl_client)-[0-9]'; }; \
    inventory >/tmp/c72.payload.before; packages >/tmp/c72.packages.before; \
    apk add --no-cache --repositories-file /dev/null --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/main \
      busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r35'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r35'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r35'; \
    inventory >/tmp/c72.payload.after; packages >/tmp/c72.packages.after; \
    cmp /tmp/c72.payload.before /tmp/c72.payload.after; cmp /tmp/c72.packages.before /tmp/c72.packages.after; \
    rm /tmp/c72.payload.before /tmp/c72.payload.after /tmp/c72.packages.before /tmp/c72.packages.after
RUN set -eu; nginx -t; nginx -v; \
    printf '%s\n' 'load_module /usr/lib/nginx/modules/ngx_http_acme_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_http_geoip_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_stream_geoip_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_http_js_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_stream_js_module.so;' \
      'load_module /usr/lib/nginx/modules/ngx_http_xslt_filter_module.so;' \
      'events {}' 'http {}' 'stream {}' > /tmp/c72-modules.conf; \
    nginx -t -c /tmp/c72-modules.conf; rm /tmp/c72-modules.conf
