FROM ghcr.io/claidd/otziv-security@sha256:81d6af3f7f762bd6d8b316e0db65df43144eb593b5fdfba262ef12c9c0bd4d25
# Restrict the signed Oracle Linux transaction to the two affected libraries.
RUN sha256sum /usr/sbin/mysqld > /tmp/mysql-engine.sha256 \
    && rpm -qa | grep -Ev '^(libzstd|openssl-libs)-[0-9]' | sort > /tmp/packages.before \
    && microdnf update -y --setopt=install_weak_deps=0 openssl-libs-3.5.10-1.0.1.el9_9 libzstd-1.5.5-1.el9_9.1 \
    && microdnf clean all \
    && sha256sum -c /tmp/mysql-engine.sha256 \
    && rpm -qa | grep -Ev '^(libzstd|openssl-libs)-[0-9]' | sort > /tmp/packages.after \
    && test "$(cat /tmp/packages.before)" = "$(cat /tmp/packages.after)" \
    && test "$(rpm -q --qf '%{EPOCH}:%{VERSION}-%{RELEASE}' openssl-libs)" = '1:3.5.10-1.0.1.el9_9' \
    && test "$(rpm -q libzstd)" = 'libzstd-1.5.5-1.el9_9.1.x86_64' \
    && test "$(rpm -q --qf '%{VERSION}' mysql-community-server-minimal)" = '9.7.3' \
    && rm /tmp/mysql-engine.sha256 /tmp/packages.before /tmp/packages.after \
    && mysqld --version
