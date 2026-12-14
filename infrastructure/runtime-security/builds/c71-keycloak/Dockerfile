FROM ghcr.io/claidd/otziv-security@sha256:5e37da651f007340a46d21f2e0a3d719f90c030890140bfbe1546670443299c2
USER 0
RUN set -eu; \
    dpkg-query -W -f='${Package}=${Version}\n' | grep -Ev '^(libc6|libc-bin|locales)=' | LC_ALL=C sort >/tmp/before.c71; \
    apt-get update; \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --only-upgrade --no-install-recommends libc6=2.35-0ubuntu3.19 libc-bin=2.35-0ubuntu3.19 locales=2.35-0ubuntu3.19; \
    for pkg in libc6 libc-bin locales; do test "$(dpkg-query -W -f='${Version}' "$pkg")" = '2.35-0ubuntu3.19'; done; \
    dpkg-query -W -f='${Package}=${Version}\n' | grep -Ev '^(libc6|libc-bin|locales)=' | LC_ALL=C sort >/tmp/after.c71; \
    diff /tmp/before.c71 /tmp/after.c71; \
    rm /tmp/before.c71 /tmp/after.c71; apt-get clean; rm -rf /var/lib/apt/lists/*
USER 1000:0
RUN --network=none /opt/keycloak/bin/kc.sh --version | grep -F "26.7.3"
