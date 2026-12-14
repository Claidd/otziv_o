FROM ghcr.io/claidd/otziv-security@sha256:04c875e27cd5a63a82b2591590ff88001b29d376851f47d05747b6217ab553ff
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/lib/php83 -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/lib/php83 -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    inventory >/tmp/c71.payload.before; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(apache2|sqlite-libs)-[0-9]' >/tmp/c71.packages.before; \
    apk add --no-cache --repositories-file /dev/null --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/main apache2=2.4.72-r0 sqlite-libs=3.54.1-r0; \
    apk --no-network info -v -e apache2 | grep -Fx 'apache2-2.4.72-r0'; \
    apk --no-network info -v -e sqlite-libs | grep -Fx 'sqlite-libs-3.54.1-r0'; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(apache2|sqlite-libs)-[0-9]' >/tmp/c71.packages.after; \
    cmp /tmp/c71.packages.before /tmp/c71.packages.after; \
    inventory >/tmp/c71.payload.after; cmp /tmp/c71.payload.before /tmp/c71.payload.after; \
    rm /tmp/c71.payload.before /tmp/c71.payload.after /tmp/c71.packages.before /tmp/c71.packages.after
RUN php -r 'if (PHP_VERSION !== "8.3.37") exit(2);' && apachectl configtest && httpd -v | grep -F 'Apache/2.4.72' && php -r 'require "/var/www/html/vendor/autoload.php"; if (\Composer\InstalledVersions::getPrettyVersion("symfony/expression-language") !== "v5.4.54") exit(2);'
