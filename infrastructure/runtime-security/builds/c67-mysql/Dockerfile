FROM ghcr.io/claidd/otziv-security@sha256:200c94f0b78df0916d165b039f56aff795889aec1f0db1fbaf667074730e1bb8

# Update the signed Oracle Linux sqlite-libs (nine HIGH CVEs fixed in el9_9) without changing mysqld or any other
# RPM. Weak dependencies stay out, so exactly this one package changes.
RUN sha256sum /usr/sbin/mysqld > /tmp/mysql-engine.sha256 \
    && rpm -qa | grep -Ev '^sqlite-libs-[0-9]' | sort > /tmp/packages.before \
    && microdnf update -y --setopt=install_weak_deps=0 sqlite-libs-3.34.1-12.el9_9 \
    && microdnf clean all \
    && sha256sum -c /tmp/mysql-engine.sha256 \
    && rpm -qa | grep -Ev '^sqlite-libs-[0-9]' | sort > /tmp/packages.after \
    && test "$(cat /tmp/packages.before)" = "$(cat /tmp/packages.after)" \
    && test "$(rpm -q sqlite-libs)" = 'sqlite-libs-3.34.1-12.el9_9.x86_64' \
    && test "$(rpm -q --qf '%{VERSION}' mysql-community-server-minimal)" = '9.7.3' \
    && rm /tmp/mysql-engine.sha256 /tmp/packages.before /tmp/packages.after \
    && mysqld --version
