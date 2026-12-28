FROM ghcr.io/claidd/otziv-security@sha256:79203a4fe3efabfeaa61cadfecc07da4addb4386d0ac2d0953d6c7296d2b1b87
# Restrict the signed Oracle Linux transaction to the two affected packages.
RUN sha256sum /usr/sbin/mysqld > /tmp/mysql-engine.sha256 \
    && rpm -qa | grep -Ev '^(shadow-utils|sqlite-libs)-[0-9]' | sort > /tmp/packages.before \
    && microdnf update -y --setopt=install_weak_deps=0 shadow-utils-4.9-17.el9_9.1 sqlite-libs-3.34.1-13.el9_9 \
    && microdnf clean all \
    && sha256sum -c /tmp/mysql-engine.sha256 \
    && rpm -qa | grep -Ev '^(shadow-utils|sqlite-libs)-[0-9]' | sort > /tmp/packages.after \
    && test "$(cat /tmp/packages.before)" = "$(cat /tmp/packages.after)" \
    && test "$(rpm -q shadow-utils)" = "shadow-utils-4.9-17.el9_9.1.x86_64" \
    && test "$(rpm -q sqlite-libs)" = "sqlite-libs-3.34.1-13.el9_9.x86_64" \
    && test "$(rpm -q --qf '%{VERSION}' mysql-community-server-minimal)" = '9.7.3' \
    && rm /tmp/mysql-engine.sha256 /tmp/packages.before /tmp/packages.after \
    && mysqld --version
