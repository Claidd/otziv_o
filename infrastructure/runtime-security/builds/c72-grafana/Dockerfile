# Rebuild the official OSS backend; keep the exact release's frontend, bundled
# plugins, configuration, entrypoint, CA store and non-root identity below.
FROM grafana/grafana@sha256:27e80e0f4fa3d423bcbbbb3418f2a6475833f94a2a88b6f2547c74830ce4286e AS upstream
FROM golang:1.27.5-bookworm@sha256:d545147393d9f53226bb60624f0f53a6173493c9d3eb456ec800e15b9152036e AS dependencies
ENV GOTOOLCHAIN=local GOMAXPROCS=2 GOMEMLIMIT=2GiB CGO_ENABLED=0 GOAMD64=v1 GOFLAGS=-p=2
ADD --checksum=sha256:d70b8c78535f4f1b49c72f23129f4a77f4a066627f4c90dd9d71cfb001ba97bc \
    https://codeload.github.com/grafana/grafana/tar.gz/81407c71e96e8351b4600164c1b4d30c8baf41d6 /tmp/source.tar.gz
WORKDIR /src
RUN tar xzf /tmp/source.tar.gz --strip-components=1 && mkdir /out \
    && cp go.mod /out/go.mod.before.txt && cp go.sum /out/go.sum.before.txt \
    && cp go.work /out/go.work.before.txt && cp go.work.sum /out/go.work.sum.before.txt
COPY --from=upstream /usr/share/grafana/bin /upstream
RUN for binary in grafana grafana-cli grafana-server; do go version -m /upstream/$binary > /out/upstream.$binary.buildinfo.txt; done
RUN --mount=type=cache,id=otziv-monitoring-go-mod,target=/go/pkg/mod,sharing=locked \
    --mount=type=cache,id=otziv-monitoring-go-build,target=/root/.cache/go-build,sharing=locked \
    go list -m all > /out/modules.before.txt \
    && go get github.com/go-jose/go-jose/v4@v4.1.6 google.golang.org/grpc@v1.83.2 github.com/apache/thrift@v0.24.0 golang.org/x/net@v0.64.0 \
       github.com/getkin/kin-openapi@v0.149.0 github.com/santhosh-tekuri/jsonschema/v6@v6.0.3 \
    && cp go.mod /out/go.mod.c55.txt \
    && go get github.com/klauspost/compress@v1.20.2 github.com/go-openapi/swag/yamlutils@v0.29.2 github.com/openfga/openfga@v1.23.0 go.opentelemetry.io/otel/sdk/log@v1.47.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc@v0.23.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp@v0.23.0 go.opentelemetry.io/otel/exporters/stdout/stdoutlog@v0.23.0 \
    && test "$(go list -m -f '{{.Version}}' github.com/klauspost/compress)" = 'v1.20.2' \
    && test "$(go list -m -f '{{.Version}}' github.com/go-openapi/swag/yamlutils)" = 'v0.29.2' \
    && test "$(go list -m -f '{{.Version}}' github.com/openfga/openfga)" = 'v1.23.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc)" = 'v0.23.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp)" = 'v0.23.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/otel/exporters/stdout/stdoutlog)" = 'v0.23.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/otel/sdk/log)" = 'v1.47.0' \
    && go mod verify && go list -m all > /out/modules.after.txt \
    && cp go.mod /out/go.mod.after.txt && cp go.sum /out/go.sum.after.txt \
    && cp go.work /out/go.work.after.txt && cp go.work.sum /out/go.work.sum.after.txt \
    && (diff -u /out/go.mod.before.txt /out/go.mod.after.txt > /out/go.mod.diff.txt || test "$?" -eq 1) \
    && (diff -u /out/modules.before.txt /out/modules.after.txt > /out/modules.diff.txt || test "$?" -eq 1)
FROM scratch AS dependency-evidence
COPY --from=dependencies /out /

FROM dependencies AS build
# Keep the C29 dependency closure and add only the fixed kin-openapi and
# jsonschema/v6 releases. Reject any other root or workspace changes.
RUN sed -e 's|github.com/go-jose/go-jose/v4 v4.1.4|github.com/go-jose/go-jose/v4 v4.1.6|' \
       -e 's|google.golang.org/grpc v1.82.1|google.golang.org/grpc v1.83.2|' \
      -e 's|go 1.25.0|go 1.26.0|' \
       -e 's|golang.org/x/net v0.57.0|golang.org/x/net v0.64.0|' \
      -e 's|golang.org/x/crypto v0.55.0|golang.org/x/crypto v0.60.0|' \
      -e 's|golang.org/x/mod v0.38.0|golang.org/x/mod v0.42.0|' \
      -e 's|golang.org/x/sync v0.22.0|golang.org/x/sync v0.25.0|' \
      -e 's|golang.org/x/sys v0.47.0|golang.org/x/sys v0.50.0|' \
      -e 's|golang.org/x/telemetry v0.0.0-20260708182218-49f421fb7959|golang.org/x/telemetry v0.0.0-20261009151841-97e8ea77aa2a|' \
      -e 's|golang.org/x/term v0.45.0|golang.org/x/term v0.48.0|' \
      -e 's|golang.org/x/text v0.41.0|golang.org/x/text v0.44.0|' \
      -e 's|golang.org/x/tools v0.48.0|golang.org/x/tools v0.52.0|' \
      -e 's|github.com/apache/thrift v0.23.1-0.20260429145742-d2acd3c49e58|github.com/apache/thrift v0.24.0|' \
      -e 's|github.com/getkin/kin-openapi v0.147.0|github.com/getkin/kin-openapi v0.149.0|' \
      -e 's|github.com/santhosh-tekuri/jsonschema/v6 v6.0.2|github.com/santhosh-tekuri/jsonschema/v6 v6.0.3|' \
      -e 's|cel.dev/expr v0.25.1|cel.dev/expr v0.25.2|' \
      -e 's|github.com/GoogleCloudPlatform/opentelemetry-operations-go/detectors/gcp v1.32.0|github.com/GoogleCloudPlatform/opentelemetry-operations-go/detectors/gcp v1.33.0|' \
      -e 's|github.com/spiffe/go-spiffe/v2 v2.6.0|github.com/spiffe/go-spiffe/v2 v2.7.0|' \
      -e 's|go.opentelemetry.io/contrib/detectors/gcp v1.43.0|go.opentelemetry.io/contrib/detectors/gcp v1.44.0|' \
      /out/go.mod.before.txt > /tmp/expected.go.mod \
    && cmp /tmp/expected.go.mod /out/go.mod.c55.txt && cmp /out/go.work.before.txt go.work \
    && mkdir /tmp/source-modules \
    && tar xzf /tmp/source.tar.gz --wildcards --strip-components=1 -C /tmp/source-modules '*/go.mod' \
    && for module in $(find . -name go.mod ! -path ./go.mod); do \
         cmp /tmp/source-modules/${module#./} "$module" || exit 1; \
       done
# OpenFGA 1.23 uses Level to skip construction of log fields. Defer filtering
# to Grafana's configured logger, as before, for all levels passed to the adapter.
RUN cd pkg/services/authz/zanzana/logger \
    && echo '7962ecb94904d5a535f85b57ecae3933cf50aced6f83990d2b17365d86466416  logger.go' | sha256sum -c - \
    && printf '\nfunc (l *ZanzanaLogger) Level() zapcore.Level { return zapcore.DebugLevel }\n' >> logger.go \
    && cp logger.go /out/zanzana-logger.go.txt
# Same release entrypoints and flags as the inspected official binaries. SQLite
# stays on modernc (CGO=0); do not substitute a CGO build or add feature tags.
RUN grep -q 'CGO_ENABLED=0$' /out/upstream.grafana.buildinfo.txt \
    && grep -q 'GOAMD64=v1$' /out/upstream.grafana.buildinfo.txt \
    && grep -q 'modernc.org/sqlite' /out/upstream.grafana.buildinfo.txt
RUN --mount=type=cache,id=otziv-monitoring-go-mod,target=/go/pkg/mod,sharing=locked \
    --mount=type=cache,id=otziv-monitoring-go-build,target=/root/.cache/go-build,sharing=locked \
    make build-go GO_BUILD_TAGS= WIRE_TAGS=oss BUILD_VERSION=12.4.10+otziv.7 \
      COMMIT_SHA=81407c71e96e8351b4600164c1b4d30c8baf41d6 BUILD_BRANCH=release-12.4.10-otziv-security \
      SOURCE_DATE_EPOCH=1787944799 \
    && cmp /out/go.mod.after.txt go.mod && cmp /out/go.work.after.txt go.work \
    && go list -m all > /out/modules.built.txt && cmp /out/modules.after.txt /out/modules.built.txt \
    && cp go.sum /out/go.sum.built.txt && cp go.work.sum /out/go.work.sum.built.txt \
    && for binary in grafana grafana-cli grafana-server; do \
         cp bin/linux/amd64/$binary /out/$binary; \
         go version -m /out/$binary > /out/$binary.buildinfo.txt; \
       done \
    && cp LICENSE /out/

FROM ghcr.io/claidd/otziv-security@sha256:48b0174f9b59681258dd56b903f17123ba5f229b31d61f233d300f16b1a7e084
USER 0
RUN set -eu; set -o pipefail; \
    inventory() { sha256sum /usr/share/grafana/bin/grafana; }; \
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
LABEL org.opencontainers.image.revision="81407c71e96e8351b4600164c1b4d30c8baf41d6" \
      org.opencontainers.image.version="12.4.10+otziv.7" \
      com.otziv.security.patch="go-jose/v4 4.1.6; Go1.27.5; grpc1.83.2; thrift0.24.0; x/net0.64.0; kin-openapi0.149.0; jsonschema/v6 6.0.3; exact required MVS; OpenSSL3.5.9; official CGO0 modernc SQLite"
COPY --from=build /out/grafana /out/grafana-cli /out/grafana-server /usr/share/grafana/bin/
COPY --from=build /out/*.txt /out/LICENSE /usr/share/otziv-build/
RUN grafana server -v | sed -e 's/Version //' > /.grafana-version && chmod 644 /.grafana-version
USER 472
LABEL com.otziv.security.c71="github.com/klauspost/compress@v1.20.2 github.com/go-openapi/swag/yamlutils@v0.29.2 github.com/openfga/openfga@v1.23.0 go.opentelemetry.io/otel/sdk/log@v1.47.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc@v0.23.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp@v0.23.0 go.opentelemetry.io/otel/exporters/stdout/stdoutlog@v0.23.0"
