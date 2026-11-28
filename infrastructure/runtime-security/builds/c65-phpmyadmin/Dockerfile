FROM ghcr.io/claidd/otziv-security@sha256:29409eda170ad3cfbe4418a9b65a663d0e57baadc619994471429bd7d63446ad
# Signed Alpine libxml2 fix; preserve the application and every unrelated package.
RUN set -eu; set -o pipefail; \
    inventory() { \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/sbin/httpd /usr/lib/php83 -exec stat -c '%a|%u|%g|%F|%N' '{}' ';' | LC_ALL=C sort; \
      find /var/www/html /etc/phpmyadmin /etc/php83 /etc/apache2 /usr/local/etc /usr/local/share/otziv /docker-entrypoint.sh /usr/local/bin /usr/bin/php83 /usr/sbin/httpd /usr/lib/php83 -type f -exec sha256sum '{}' ';' | LC_ALL=C sort; \
    }; \
    inventory > /tmp/c65.payload.before; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(libxml2)-[0-9]' > /tmp/c65.packages.before; \
    apk add --no-cache --repositories-file /dev/null \
      --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/main \
      --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/community libxml2=2.13.9-r5; \
    apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(libxml2)-[0-9]' > /tmp/c65.packages.after; \
    cmp /tmp/c65.packages.before /tmp/c65.packages.after; \
    inventory > /tmp/c65.payload.after; cmp /tmp/c65.payload.before /tmp/c65.payload.after; \
    rm /tmp/c65.payload.before /tmp/c65.payload.after /tmp/c65.packages.before /tmp/c65.packages.after
RUN php -r 'if (PHP_VERSION !== "8.3.37") exit(2);' && apachectl configtest && httpd -v | grep -F 'Apache/2.4.71' && php -r 'require "/var/www/html/vendor/autoload.php"; if (\Composer\InstalledVersions::getPrettyVersion("symfony/expression-language") !== "v5.4.54") exit(2);'
LABEL com.otziv.security.c65="Official libxml2 fix; application and unrelated packages unchanged"
