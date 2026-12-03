FROM ghcr.io/claidd/otziv-security@sha256:9de7f07409fc3aa2b3cb67405f6d13beb0859a0fb7ac013596d80bd82697f338
# Official Alpine 3.24 busybox 1.37.0-r32 (CVE-2026-140044) and OpenSSL 3.5.10-r0
# (CVE-2026-107494, CVE-2026-124709) updates; reject unrelated package and payload changes.
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /usr/local/bin /usr/share/otziv-build -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /usr/local/bin /usr/share/otziv-build -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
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
RUN /usr/local/bin/versitygw --version | grep -Fx 'Version  : v1.8.0'
LABEL com.otziv.security.c68="C68: official Alpine busybox and OpenSSL security packages; application and unrelated packages unchanged"
