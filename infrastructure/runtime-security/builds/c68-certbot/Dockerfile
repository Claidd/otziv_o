FROM ghcr.io/claidd/otziv-security@sha256:ba8083c2e4ed8eb3ade559c2bb1f72a2ff3ae62847f7601c5729910026bd1fc7
# Official Alpine 3.23 busybox 1.37.0-r31 (CVE-2026-140044) and OpenSSL 3.5.10-r0
# (CVE-2026-107494, CVE-2026-124709) updates; reject unrelated package and payload changes.
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /opt/certbot /usr/local/bin /usr/local/lib -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /opt/certbot /usr/local/bin /usr/local/lib -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r30'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r30'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r30'; \
    apk --no-network info -v -e libcrypto3 | grep -Fx 'libcrypto3-3.5.8-r0'; \
    apk --no-network info -v -e libssl3 | grep -Fx 'libssl3-3.5.8-r0'; \
    apk --no-network info -v -e openssl | grep -Fx 'openssl-3.5.8-r0'; \
    inventory > /tmp/c68.payload.before; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(busybox|busybox-binsh|ssl_client|libcrypto3|libssl3|openssl)-[0-9]' > /tmp/c68.packages.before; \
    apk add --no-cache --repositories-file /dev/null \
      --repository https://dl-cdn.alpinelinux.org/alpine/v3.23/main \
      busybox=1.37.0-r31 busybox-binsh=1.37.0-r31 ssl_client=1.37.0-r31 libcrypto3=3.5.10-r0 libssl3=3.5.10-r0 openssl=3.5.10-r0; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r31'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r31'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r31'; \
    apk --no-network info -v -e libcrypto3 | grep -Fx 'libcrypto3-3.5.10-r0'; \
    apk --no-network info -v -e libssl3 | grep -Fx 'libssl3-3.5.10-r0'; \
    apk --no-network info -v -e openssl | grep -Fx 'openssl-3.5.10-r0'; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(busybox|busybox-binsh|ssl_client|libcrypto3|libssl3|openssl)-[0-9]' > /tmp/c68.packages.after; \
    cmp /tmp/c68.packages.before /tmp/c68.packages.after; \
    inventory > /tmp/c68.payload.after; cmp /tmp/c68.payload.before /tmp/c68.payload.after; \
    rm /tmp/c68.payload.before /tmp/c68.payload.after /tmp/c68.packages.before /tmp/c68.packages.after
RUN PYTHONDONTWRITEBYTECODE=1 certbot --version && PYTHONDONTWRITEBYTECODE=1 python -c 'import certifi, ssl; assert certifi.__version__ == "2026.10.19"; assert ssl.OPENSSL_VERSION.startswith("OpenSSL 3.5.10 ")' && openssl version | grep -F 'OpenSSL 3.5.10 '
LABEL com.otziv.security.c68="C68: official Alpine busybox and OpenSSL security packages; application and unrelated packages unchanged"
