FROM ghcr.io/claidd/otziv-security@sha256:fe5f764365e2b0d20fba9ae2e8a9a940f8ce70f7cad7c2844bbfb738215ca19c
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /opt/certbot /usr/local/bin /usr/local/lib -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /opt/certbot /usr/local/bin /usr/local/lib -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    packages() { apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(sqlite-libs)-[0-9]'; }; \
    inventory >/tmp/c75.payload.before; packages >/tmp/c75.packages.before; \
    apk add --no-cache --repositories-file /dev/null --repository https://dl-cdn.alpinelinux.org/alpine/v3.23/main \
      sqlite-libs=3.54.1-r2; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r34'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r34'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r34'; \
    apk --no-network info -v -e sqlite-libs | grep -Fx 'sqlite-libs-3.54.1-r2'; \
    inventory >/tmp/c75.payload.after; packages >/tmp/c75.packages.after; \
    cmp /tmp/c75.payload.before /tmp/c75.payload.after; cmp /tmp/c75.packages.before /tmp/c75.packages.after; \
    rm /tmp/c75.payload.before /tmp/c75.payload.after /tmp/c75.packages.before /tmp/c75.packages.after
RUN PYTHONDONTWRITEBYTECODE=1 certbot --version && PYTHONDONTWRITEBYTECODE=1 python -c 'import certifi, ssl; assert certifi.__version__ == "2026.10.19"; assert ssl.OPENSSL_VERSION.startswith("OpenSSL 3.5.10 ")' && openssl version | grep -F 'OpenSSL 3.5.10 '
