FROM golang:1.27.4-bookworm@sha256:4fa7c968ba93f1635670522dbb01a2c78150443e1385746924566079f36570ea AS build
ENV GOTOOLCHAIN=local GOWORK=off GOMAXPROCS=2 GOMEMLIMIT=2GiB CGO_ENABLED=0 GOAMD64=v1 GOFLAGS=-mod=mod
ADD --checksum=sha256:0ac3f5f81bcf8833a9d5c4bc134721fa95d7f062bd48eb1ed18bd5edd738e78b \
    https://codeload.github.com/versity/versitygw/tar.gz/refs/tags/v1.8.0 /tmp/source.tar.gz
WORKDIR /src
RUN tar xzf /tmp/source.tar.gz --strip-components=1 && mkdir /out \
    && cp go.mod /out/go.mod.before.txt && cp go.sum /out/go.sum.before.txt
RUN --mount=type=cache,id=otziv-monitoring-go-mod,target=/go/pkg/mod,sharing=locked \
    --mount=type=cache,id=otziv-monitoring-go-build,target=/root/.cache/go-build,sharing=locked \
    go get golang.org/x/net@v0.62.0 github.com/klauspost/compress@v1.20.2 && go mod verify \
    && go build -p 2 -trimpath \
       -ldflags '-s -w -X=main.Build=otziv-c36 -X=main.Version=v1.8.0 -X=main.BuildTime=2026-10-21T00:00:00Z' \
       -o /out/versitygw ./cmd/versitygw \
    && cp go.mod /out/go.mod.after.txt && cp go.sum /out/go.sum.after.txt \
    && (diff -u /out/go.mod.before.txt /out/go.mod.after.txt > /out/modules.diff.txt || test "$?" -eq 1) \
    && go version -m /out/versitygw > /out/versitygw.buildinfo.txt
FROM ghcr.io/claidd/otziv-security@sha256:e01f0ba17f6d2569aa45037a1d5b8633e2abd31363456454719f8ecd17458415
LABEL org.opencontainers.image.source="https://github.com/versity/versitygw" \
      org.opencontainers.image.version="v1.8.0-otziv.c36" \
      com.otziv.security.patch="Go1.27.4; x/net0.62.0; parent Alpine security packages preserved"
COPY --from=build /out/versitygw /usr/local/bin/versitygw
COPY --from=build /out/*.txt /usr/share/otziv-build/versity-c36/
LABEL com.otziv.security.c71="github.com/klauspost/compress@v1.20.2"
