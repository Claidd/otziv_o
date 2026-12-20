FROM ghcr.io/claidd/otziv-security@sha256:eb9e544899711bbae9ea517482bccdbd740968a42146a7ea77462f394d3a9cf7
# Restrict the signed Oracle Linux transaction to the affected libraries.
RUN sha256sum /usr/sbin/mysqld > /tmp/mysql-engine.sha256 \
    && rpm -qa | grep -Ev '^(glibc|glibc-common|glibc-minimal-langpack|libxml2)-[0-9]' | sort > /tmp/packages.before \
    && microdnf update -y --setopt=install_weak_deps=0 glibc-2.34-290.0.1.el9_9.3 glibc-common-2.34-290.0.1.el9_9.3 glibc-minimal-langpack-2.34-290.0.1.el9_9.3 libxml2-2.9.13-18.el9_9.2 \
    && microdnf clean all \
    && sha256sum -c /tmp/mysql-engine.sha256 \
    && rpm -qa | grep -Ev '^(glibc|glibc-common|glibc-minimal-langpack|libxml2)-[0-9]' | sort > /tmp/packages.after \
    && test "$(cat /tmp/packages.before)" = "$(cat /tmp/packages.after)" \
    && test "$(rpm -q glibc)" = "glibc-2.34-290.0.1.el9_9.3.x86_64" \
    && test "$(rpm -q glibc-common)" = "glibc-common-2.34-290.0.1.el9_9.3.x86_64" \
    && test "$(rpm -q glibc-minimal-langpack)" = "glibc-minimal-langpack-2.34-290.0.1.el9_9.3.x86_64" \
    && test "$(rpm -q libxml2)" = "libxml2-2.9.13-18.el9_9.2.x86_64" \
    && test "$(rpm -q --qf '%{VERSION}' mysql-community-server-minimal)" = '9.7.3' \
    && rm /tmp/mysql-engine.sha256 /tmp/packages.before /tmp/packages.after \
    && mysqld --version
