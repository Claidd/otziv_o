FROM ghcr.io/claidd/otziv-security@sha256:db90839079c6b752b8de517509e6e39a55e20e38b133cc36aa314f6663582abc
# Official Alpine 3.24 busybox 1.37.0-r32 (CVE-2026-140044) and OpenSSL 3.5.10-r0
# (CVE-2026-107494, CVE-2026-124709) updates; reject unrelated package and payload changes.
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/sbin/httpd /usr/lib/php83 -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/sbin/httpd /usr/lib/php83 -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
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
RUN php -r 'if (PHP_VERSION !== "8.3.37") exit(2);' && apachectl configtest && httpd -v | grep -F 'Apache/2.4.71' && php -r 'require "/var/www/html/vendor/autoload.php"; if (\Composer\InstalledVersions::getPrettyVersion("symfony/expression-language") !== "v5.4.54") exit(2);'
LABEL com.otziv.security.c68="C68: official Alpine busybox and OpenSSL security packages; application and unrelated packages unchanged"
