FROM ghcr.io/claidd/otziv-security@sha256:a1dcf2979da4fa220fec16a187515e297655a45c4443666c5af9d163bba90052
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /opt/certbot /usr/local/bin /usr/local/lib -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /opt/certbot /usr/local/bin /usr/local/lib -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    packages() { apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(busybox|busybox-binsh|ssl_client|sqlite-libs)-[0-9]'; }; \
    inventory >/tmp/c72.payload.before; packages >/tmp/c72.packages.before; \
    apk add --no-cache --repositories-file /dev/null --repository https://dl-cdn.alpinelinux.org/alpine/v3.23/main \
      busybox=1.37.0-r34 busybox-binsh=1.37.0-r34 ssl_client=1.37.0-r34 sqlite-libs=3.54.1-r1; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r34'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r34'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r34'; \
    apk --no-network info -v -e sqlite-libs | grep -Fx 'sqlite-libs-3.54.1-r1'; \
    inventory >/tmp/c72.payload.after; packages >/tmp/c72.packages.after; \
    cmp /tmp/c72.payload.before /tmp/c72.payload.after; cmp /tmp/c72.packages.before /tmp/c72.packages.after; \
    rm /tmp/c72.payload.before /tmp/c72.payload.after /tmp/c72.packages.before /tmp/c72.packages.after
RUN PYTHONDONTWRITEBYTECODE=1 certbot --version && PYTHONDONTWRITEBYTECODE=1 python -c 'import certifi, ssl; assert certifi.__version__ == "2026.10.19"; assert ssl.OPENSSL_VERSION.startswith("OpenSSL 3.5.10 ")' && openssl version | grep -F 'OpenSSL 3.5.10 '
