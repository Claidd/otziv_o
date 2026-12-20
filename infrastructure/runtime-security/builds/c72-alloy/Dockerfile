FROM golang:1.27.5-bookworm@sha256:d545147393d9f53226bb60624f0f53a6173493c9d3eb456ec800e15b9152036e AS source
ADD --checksum=sha256:69efdb87a91bb538323f5ccb6bcd86240cee3a78ee97632bd1005c434344c7f1 \
    https://codeload.github.com/grafana/alloy/tar.gz/becfd489a7bb459c0496893b555fb87a003296b1 /tmp/source.tar.gz
WORKDIR /src
RUN tar xzf /tmp/source.tar.gz --strip-components=1

# Keep the vendor's CGO/systemd/UI build dependencies and replace only Go.
FROM grafana/alloy-build-image:v0.1.35@sha256:9fa2a341b53503ce42cf9900c401d689a68ea67cdec6a20f53d72e3665fb8dc6 AS build
RUN rm -rf /usr/local/go
COPY --from=source /usr/local/go /usr/local/go
ENV GOTOOLCHAIN=local GOWORK=off GOMAXPROCS=2 GOMEMLIMIT=2GiB GOFLAGS=-mod=mod
COPY --from=source /src /src
# WithTelemetrySDK and the Alloy service attributes must use the same resource schema.
RUN echo 'bf3f50592bc46f4f2d74795d291585cb3c3c194464f3699d1ff51c67bbe9f5cc  /src/internal/runtime/tracing/tracing.go' | sha256sum -c - \
    && sed -i 's|go.opentelemetry.io/otel/semconv/v1\.41\.0"|go.opentelemetry.io/otel/semconv/v1.43.0"|' /src/internal/runtime/tracing/tracing.go \
    && grep -Fq 'go.opentelemetry.io/otel/semconv/v1.43.0"' /src/internal/runtime/tracing/tracing.go
WORKDIR /src/internal/web/ui
RUN --mount=type=cache,id=otziv-alloy-npm,target=/root/.npm,sharing=locked \
    npm ci --no-audit --no-fund && npm run build
WORKDIR /src
RUN mkdir /out && cp go.mod /out/root.go.mod.before.txt && cp go.sum /out/root.go.sum.before.txt \
    && cp collector/go.mod /out/collector.go.mod.before.txt && cp collector/go.sum /out/collector.go.sum.before.txt
# Use the fixed upstream HTTP and gRPC modules. Retain only the legacy Go
# keepalive fields used by this release's receivers in an isolated vendor tree.
# Keep the verified module cache untouched and ship the exact delta with the binary.
COPY builds/c71-confighttp-keepalive.patch /out/confighttp-compat.patch.txt
RUN echo '2dffe2b382157cd26d35e6bbc516c7ae9050dadf1278e16739a9fad8a08729cf  /out/confighttp-compat.patch.txt' | sha256sum -c -
RUN --mount=type=cache,id=otziv-monitoring-go-mod,target=/go/pkg/mod,sharing=locked \
    --mount=type=cache,id=otziv-monitoring-go-build,target=/root/.cache/go-build,sharing=locked \
    go get github.com/go-jose/go-jose/v4@v4.1.6 google.golang.org/grpc@v1.83.2 golang.org/x/net@v0.64.0 \
    && go -C collector get github.com/go-jose/go-jose/v4@v4.1.6 google.golang.org/grpc@v1.83.2 golang.org/x/net@v0.64.0 \
    && sed -e 's|github.com/go-jose/go-jose/v4 v4.1.4|github.com/go-jose/go-jose/v4 v4.1.6|' \
       -e '/google.golang.org\/grpc /d' \
       -e 's|golang.org/x/crypto v0.55.0|golang.org/x/crypto v0.60.0|' \
       -e 's|golang.org/x/mod v0.40.0|golang.org/x/mod v0.42.0|' \
       -e 's|golang.org/x/net v0.58.0|golang.org/x/net v0.64.0|' \
       -e 's|golang.org/x/sync v0.22.0|golang.org/x/sync v0.25.0|' \
       -e 's|golang.org/x/sys v0.47.0|golang.org/x/sys v0.50.0|' \
       -e 's|golang.org/x/term v0.45.0|golang.org/x/term v0.48.0|' \
       -e 's|golang.org/x/text v0.41.0|golang.org/x/text v0.44.0|' \
       -e 's|golang.org/x/tools v0.49.0|golang.org/x/tools v0.52.0|' \
       -e 's|golang.org/x/telemetry v0.0.0-20260811182544-a038080d80e5|golang.org/x/telemetry v0.0.0-20261009151841-97e8ea77aa2a|' \
       /out/root.go.mod.before.txt > /tmp/before \
    && sed '/google.golang.org\/grpc /d' go.mod > /tmp/after && cmp /tmp/before /tmp/after \
    && sed -e 's|github.com/go-jose/go-jose/v4 v4.1.4|github.com/go-jose/go-jose/v4 v4.1.6|' \
       -e '/google.golang.org\/grpc /d' \
       -e 's|golang.org/x/crypto v0.55.0|golang.org/x/crypto v0.60.0|' \
       -e 's|golang.org/x/mod v0.40.0|golang.org/x/mod v0.42.0|' \
       -e 's|golang.org/x/net v0.58.0|golang.org/x/net v0.64.0|' \
       -e 's|golang.org/x/sync v0.22.0|golang.org/x/sync v0.25.0|' \
       -e 's|golang.org/x/sys v0.47.0|golang.org/x/sys v0.50.0|' \
       -e 's|golang.org/x/term v0.45.0|golang.org/x/term v0.48.0|' \
       -e 's|golang.org/x/text v0.41.0|golang.org/x/text v0.44.0|' \
       -e 's|golang.org/x/tools v0.49.0|golang.org/x/tools v0.52.0|' \
       -e 's|golang.org/x/telemetry v0.0.0-20260811182544-a038080d80e5|golang.org/x/telemetry v0.0.0-20261009151841-97e8ea77aa2a|' \
       /out/collector.go.mod.before.txt > /tmp/before \
    && sed '/google.golang.org\/grpc /d' collector/go.mod > /tmp/after && cmp /tmp/before /tmp/after \
    && go get github.com/klauspost/compress@v1.20.3 github.com/go-openapi/swag/yamlutils@v0.28.0 go.opentelemetry.io/collector/config/configgrpc@v1.71.0 go.opentelemetry.io/collector/config/confighttp@v1.71.0 go.opentelemetry.io/collector/receiver/otlpreceiver@v0.165.0 go.opentelemetry.io/otel/sdk/log@v1.47.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc@v0.23.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp@v0.23.0 go.opentelemetry.io/otel/exporters/stdout/stdoutlog@v0.23.0 go.opentelemetry.io/contrib/bridges/otelzap@v0.21.0 \
    && test "$(go list -m -f '{{.Version}}' github.com/klauspost/compress)" = 'v1.20.3' \
    && test "$(go list -m -f '{{.Version}}' github.com/go-openapi/swag/yamlutils)" = 'v0.28.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/collector/config/configgrpc)" = 'v1.71.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/collector/config/confighttp)" = 'v1.71.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/collector/receiver/otlpreceiver)" = 'v0.165.0' \
    && go -C collector get github.com/go-openapi/runtime/server-middleware@v0.30.0 github.com/klauspost/compress@v1.20.3 github.com/go-openapi/swag/yamlutils@v0.28.0 go.opentelemetry.io/collector/config/configgrpc@v1.71.0 go.opentelemetry.io/collector/config/confighttp@v1.71.0 go.opentelemetry.io/collector/receiver/otlpreceiver@v0.165.0 go.opentelemetry.io/otel/sdk/log@v1.47.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc@v0.23.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp@v0.23.0 go.opentelemetry.io/otel/exporters/stdout/stdoutlog@v0.23.0 go.opentelemetry.io/contrib/bridges/otelzap@v0.21.0 \
    && for dir in . collector; do \
         test "$(go -C "$dir" list -m -f '{{.Version}}' go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc)" = 'v0.23.0' && \
         test "$(go -C "$dir" list -m -f '{{.Version}}' go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp)" = 'v0.23.0' && \
         test "$(go -C "$dir" list -m -f '{{.Version}}' go.opentelemetry.io/otel/exporters/stdout/stdoutlog)" = 'v0.23.0' && \
         test "$(go -C "$dir" list -m -f '{{.Version}}' go.opentelemetry.io/otel/sdk/log)" = 'v1.47.0' && \
         test "$(go -C "$dir" list -m -f '{{.Version}}' go.opentelemetry.io/contrib/bridges/otelzap)" = 'v0.21.0' || exit 1; \
       done \
    && go mod verify && go -C collector mod verify \
    && test "$(go -C collector list -m -f '{{.Version}}' github.com/go-openapi/runtime/server-middleware)" = 'v0.30.0' \
    && cp collector/go.mod /tmp/collector.pinned.mod \
    && test "$(go -C collector list -m -f '{{.Version}}' golang.org/x/tools)" = 'v0.52.0' \
    && go -C collector mod download \
    && go -C collector list -mod=mod -deps -test -tags 'gore2regex netgo embedalloyui promtail_journal_enabled' ./... \
         golang.org/x/tools/cmd/goimports golang.org/x/tools/cmd/stringer golang.org/x/tools/go/packages > /tmp/collector-deps \
    && diff -u /tmp/collector.pinned.mod collector/go.mod \
    && make download-beyla \
    && go -C collector mod vendor \
    && go -C collector mod verify \
    && (cd collector/vendor/go.opentelemetry.io/collector/config/confighttp \
        && echo 'd170d4285f2c23611291c084d4648b78bf0c754a233b09eaba9ac00e8809113f  client.go' | sha256sum -c - \
        && echo 'b875d56f20845d706dee519e08f502a5e7f83da6481eca548a83beb72852dc42  server.go' | sha256sum -c - \
        && echo 'd66308d8b3c667962d76fe73109a9372f2951e04321327668cc3ed0e68385c9f  generated_config.go' | sha256sum -c - \
        && git apply --check /out/confighttp-compat.patch.txt \
        && git apply /out/confighttp-compat.patch.txt \
        && gofmt -w client.go server.go generated_config.go \
        && sha256sum client.go server.go generated_config.go > /out/confighttp-compat.sha256.txt) \
    && RELEASE_BUILD=1 VERSION=1.19.2-otziv.4 GO_TAGS='netgo embedalloyui promtail_journal_enabled' \
       SKIP_UI_BUILD=1 SKIP_CODE_GENERATION=1 GO_FLAGS='-p=2 -trimpath -mod=vendor' make alloy \
       GIT_REVISION=becfd489a7bb459c0496893b555fb87a003296b1 GIT_BRANCH=release-1.19 BUILDER_USER=otziv-security BUILDER_HOST=build \
    && cp go.mod /out/root.go.mod.after.txt && cp go.sum /out/root.go.sum.after.txt \
    && cp collector/go.mod /out/collector.go.mod.after.txt && cp collector/go.sum /out/collector.go.sum.after.txt \
    && (diff -u /out/root.go.mod.before.txt /out/root.go.mod.after.txt > /out/root.modules.diff.txt || test "$?" -eq 1) \
    && (diff -u /out/collector.go.mod.before.txt /out/collector.go.mod.after.txt > /out/collector.modules.diff.txt || test "$?" -eq 1) \
    && cp LICENSE /out/ && go version -m build/alloy > /out/alloy.buildinfo.txt

# Capture the complete import closure with the exact build tags from the binary
# build. The Docker CVEs tracked for this component affect daemon packages.
FROM build AS closure
RUN --mount=type=cache,id=otziv-monitoring-go-mod,target=/go/pkg/mod,sharing=locked \
    --mount=type=cache,id=otziv-monitoring-go-build,target=/root/.cache/go-build,sharing=locked \
    go -C collector list -mod=vendor -deps -tags 'gore2regex netgo embedalloyui promtail_journal_enabled' \
      -f '{{.ImportPath}}' . | LC_ALL=C sort -u > /out/alloy.packages.txt \
    && grep -qx 'github.com/docker/docker/client' /out/alloy.packages.txt \
    && ! grep -Eq '^(github.com/docker/docker/daemon|github.com/moby/moby(/v2)?/daemon)(/|$)' /out/alloy.packages.txt \
    && test "$(wc -l < /out/alloy.packages.txt)" -gt 1000

# C23 runtime carries the reviewed Ubuntu OpenSSL 3.0.13-0ubuntu3.16 patch.
FROM ghcr.io/claidd/otziv-security@sha256:2226ca698c8c6af3c19c9acce6ba2a3f7879338333572f45c6600611f8df10c9
RUN set -eu; \
    dpkg-query -W -f='${Package}=${Version}\n' | grep -Ev '^(login|passwd)=' | LC_ALL=C sort >/tmp/before.c72; \
    apt-get update; \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --only-upgrade --no-install-recommends login=1:4.13+dfsg1-4ubuntu3.4 passwd=1:4.13+dfsg1-4ubuntu3.4; \
    for pkg in login passwd; do test "$(dpkg-query -W -f='${Version}' "$pkg")" = '1:4.13+dfsg1-4ubuntu3.4'; done; \
    dpkg-query -W -f='${Package}=${Version}\n' | grep -Ev '^(login|passwd)=' | LC_ALL=C sort >/tmp/after.c72; \
    diff /tmp/before.c72 /tmp/after.c72; \
    rm /tmp/before.c72 /tmp/after.c72; apt-get clean; rm -rf /var/lib/apt/lists/*
LABEL org.opencontainers.image.source="https://github.com/grafana/alloy" \
      org.opencontainers.image.revision="becfd489a7bb459c0496893b555fb87a003296b1" \
      org.opencontainers.image.version="1.19.2-otziv.4" \
      com.otziv.security.patch="go-jose/v4 4.1.6; Go1.27.5; google.golang.org/grpc1.83.2; original UI lock and vendor build tags" \
      com.otziv.security.proof="alloy-daemon-c72"
COPY --from=build /src/build/alloy /bin/alloy
COPY --from=build /out/*.txt /out/LICENSE /usr/share/otziv-build/
COPY --from=closure /out/alloy.packages.txt /usr/share/otziv-build/alloy.packages.txt
LABEL com.otziv.security.c71="github.com/klauspost/compress@v1.20.3 github.com/go-openapi/swag/yamlutils@v0.28.0 go.opentelemetry.io/collector/config/configgrpc@v1.71.0 go.opentelemetry.io/collector/config/confighttp@v1.71.0 go.opentelemetry.io/collector/receiver/otlpreceiver@v0.165.0 go.opentelemetry.io/otel/sdk/log@v1.47.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc@v0.23.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp@v0.23.0 go.opentelemetry.io/otel/exporters/stdout/stdoutlog@v0.23.0 go.opentelemetry.io/contrib/bridges/otelzap@v0.21.0"

LABEL com.otziv.security.c71-compat="confighttp v1.71.0 plus Go keepalive aliases, patch sha256:2dffe2b382157cd26d35e6bbc516c7ae9050dadf1278e16739a9fad8a08729cf"
