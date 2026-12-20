FROM golang:1.27.5-bookworm@sha256:d545147393d9f53226bb60624f0f53a6173493c9d3eb456ec800e15b9152036e AS build
ENV GOTOOLCHAIN=local GOWORK=off GOMAXPROCS=2 GOMEMLIMIT=2GiB CGO_ENABLED=0 GOAMD64=v1 GOFLAGS=-mod=mod
ADD --checksum=sha256:0ac3f5f81bcf8833a9d5c4bc134721fa95d7f062bd48eb1ed18bd5edd738e78b \
    https://codeload.github.com/versity/versitygw/tar.gz/refs/tags/v1.8.0 /tmp/source.tar.gz
WORKDIR /src
RUN tar xzf /tmp/source.tar.gz --strip-components=1 && mkdir /out \
    && cp go.mod /out/go.mod.before.txt && cp go.sum /out/go.sum.before.txt
RUN --mount=type=cache,id=otziv-monitoring-go-mod,target=/go/pkg/mod,sharing=locked \
    --mount=type=cache,id=otziv-monitoring-go-build,target=/root/.cache/go-build,sharing=locked \
    go get golang.org/x/net@v0.64.0 github.com/klauspost/compress@v1.20.2 && go mod verify \
    && go build -p 2 -trimpath \
       -ldflags '-s -w -X=main.Build=otziv-c36 -X=main.Version=v1.8.0 -X=main.BuildTime=2026-10-21T00:00:00Z' \
       -o /out/versitygw ./cmd/versitygw \
    && cp go.mod /out/go.mod.after.txt && cp go.sum /out/go.sum.after.txt \
    && (diff -u /out/go.mod.before.txt /out/go.mod.after.txt > /out/modules.diff.txt || test "$?" -eq 1) \
    && go version -m /out/versitygw > /out/versitygw.buildinfo.txt
FROM ghcr.io/claidd/otziv-security@sha256:d4d55b820bd7746521130972f29268c2ecb438ec00dad5251b773eb5fd145fdb
RUN set -eu; set -o pipefail; \
    inventory() { sha256sum /usr/local/bin/versitygw; }; \
    packages() { apk --no-network info -v | LC_ALL=C sort | grep -Ev '^(busybox|busybox-binsh|ssl_client)-[0-9]'; }; \
    inventory >/tmp/c72.payload.before; packages >/tmp/c72.packages.before; \
    apk add --no-cache --repositories-file /dev/null --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/main \
      busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35; \
    apk --no-network info -v -e busybox | grep -Fx 'busybox-1.37.0-r35'; \
    apk --no-network info -v -e busybox-binsh | grep -Fx 'busybox-binsh-1.37.0-r35'; \
    apk --no-network info -v -e ssl_client | grep -Fx 'ssl_client-1.37.0-r35'; \
    inventory >/tmp/c72.payload.after; packages >/tmp/c72.packages.after; \
    cmp /tmp/c72.payload.before /tmp/c72.payload.after; cmp /tmp/c72.packages.before /tmp/c72.packages.after; \
    rm /tmp/c72.payload.before /tmp/c72.payload.after /tmp/c72.packages.before /tmp/c72.packages.after
LABEL org.opencontainers.image.source="https://github.com/versity/versitygw" \
      org.opencontainers.image.version="v1.8.0-otziv.c36" \
      com.otziv.security.patch="Go1.27.5; x/net0.64.0; updated Alpine busybox"
COPY --from=build /out/versitygw /usr/local/bin/versitygw
COPY --from=build /out/*.txt /usr/share/otziv-build/versity-c36/
LABEL com.otziv.security.c71="github.com/klauspost/compress@v1.20.2"
