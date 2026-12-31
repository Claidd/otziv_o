FROM ghcr.io/claidd/otziv-security@sha256:fe1c26559d5aca56c09540b032264428898db15e90c33fcd75dea7af14fcba4c
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/lib/php83 -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/lib/php83 -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    packages() { apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(sqlite-libs)-[0-9]'; }; \
    inventory >/tmp/c75.payload.before; packages >/tmp/c75.packages.before; \
    apk add --no-cache --repositories-file /dev/null --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/main \
      sqlite-libs=3.54.1-r2; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r35'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r35'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r35'; \
    apk --no-network info -v -e sqlite-libs | grep -Fx 'sqlite-libs-3.54.1-r2'; \
    inventory >/tmp/c75.payload.after; packages >/tmp/c75.packages.after; \
    cmp /tmp/c75.payload.before /tmp/c75.payload.after; cmp /tmp/c75.packages.before /tmp/c75.packages.after; \
    rm /tmp/c75.payload.before /tmp/c75.payload.after /tmp/c75.packages.before /tmp/c75.packages.after
RUN php -r 'if (PHP_VERSION !== "8.3.37") exit(2);' && apachectl configtest && httpd -v | grep -F 'Apache/2.4.72' && php -r 'require "/var/www/html/vendor/autoload.php"; if (\Composer\InstalledVersions::getPrettyVersion("symfony/expression-language") !== "v5.4.54") exit(2);'
