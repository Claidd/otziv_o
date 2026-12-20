FROM ghcr.io/claidd/otziv-security@sha256:c26d5a816830ed7652851953e5a0746122456dd57a07f8a003e1e60158eb31c3
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/lib/php83 -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/lib/php83 -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    packages() { apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(busybox|busybox-binsh|ssl_client|sqlite-libs)-[0-9]'; }; \
    inventory >/tmp/c72.payload.before; packages >/tmp/c72.packages.before; \
    apk add --no-cache --repositories-file /dev/null --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/main \
      busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 sqlite-libs=3.54.1-r1; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r35'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r35'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r35'; \
    apk --no-network info -v -e sqlite-libs | grep -Fx 'sqlite-libs-3.54.1-r1'; \
    inventory >/tmp/c72.payload.after; packages >/tmp/c72.packages.after; \
    cmp /tmp/c72.payload.before /tmp/c72.payload.after; cmp /tmp/c72.packages.before /tmp/c72.packages.after; \
    rm /tmp/c72.payload.before /tmp/c72.payload.after /tmp/c72.packages.before /tmp/c72.packages.after
RUN php -r 'if (PHP_VERSION !== "8.3.37") exit(2);' && apachectl configtest && httpd -v | grep -F 'Apache/2.4.72' && php -r 'require "/var/www/html/vendor/autoload.php"; if (\Composer\InstalledVersions::getPrettyVersion("symfony/expression-language") !== "v5.4.54") exit(2);'
