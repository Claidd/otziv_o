FROM golang:1.27.5-bookworm@sha256:d545147393d9f53226bb60624f0f53a6173493c9d3eb456ec800e15b9152036e AS source
ADD --checksum=sha256:69efdb87a91bb538323f5ccb6bcd86240cee3a78ee97632bd1005c434344c7f1 \
    https://codeload.github.com/grafana/alloy/tar.gz/becfd489a7bb459c0496893b555fb87a003296b1 /tmp/source.tar.gz
WORKDIR /src
RUN tar xzf /tmp/source.tar.gz --strip-components=1

# Grafana Alloy PR 7079 switches cAdvisor to the split Moby client.
# Alloy 1.19 lacks the newer integration logger option.
ADD --checksum=sha256:1158a7086158178da005cfd9728c391ace8de797a51cc2084653c45cb2ec9ab7 \
    https://raw.githubusercontent.com/grafana/alloy/4ade38cae95b4b46667341acad4eefc0e4ad5560/internal/static/integrations/cadvisor/cadvisor.go /tmp/cadvisor.go
RUN echo '34438f177dd114d54b73cfda9041d3ba9cfdfb93d0487f8a3bceff453cc86085  internal/static/integrations/cadvisor/cadvisor.go' | sha256sum -c - \
    && sed '/integrations\.WithLogger(l),/d' /tmp/cadvisor.go > internal/static/integrations/cadvisor/cadvisor.go \
    && echo '3288a104c52e44ebcbab5729c401879b40bb4510c4007aa0e017dc7589edef4b  internal/static/integrations/cadvisor/cadvisor.go' | sha256sum -c -

# Rebuild C72 with Grafana's upstream Snowflake exporter change (PR 87).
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
# The SQL exporter also registers Snowflake. Change its one generated blank
# import in the isolated vendor tree so the two exporters share one v2 driver.
# Keep the verified module cache untouched and pin both file hashes.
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
    && for dir in . collector; do \
         go -C "$dir" mod edit -droprequire=github.com/snowflakedb/gosnowflake -droprequire=github.com/docker/docker \
           -require=github.com/google/cadvisor@v0.60.5 -require=github.com/google/cadvisor/lib@v0.0.0 \
           -replace=github.com/google/cadvisor=github.com/grafana/cadvisor@v0.0.0-20260914142459-6f984a063abc \
           -replace=github.com/google/cadvisor/lib=github.com/grafana/cadvisor/lib@v0.0.0-20260914142459-6f984a063abc \
           -replace=github.com/opencontainers/runc=github.com/opencontainers/runc@v1.3.7 && \
         go -C "$dir" get github.com/grafana/snowflake-prometheus-exporter@v0.0.0-20261007132928-5be547ff96d8 github.com/snowflakedb/gosnowflake/v2@v2.2.0 github.com/gabriel-vasile/mimetype@v1.4.17 && \
         test "$(go -C "$dir" list -m -f '{{.Version}}' github.com/grafana/snowflake-prometheus-exporter)" = 'v0.0.0-20261007132928-5be547ff96d8' && \
         test "$(go -C "$dir" list -m -f '{{.Version}}' github.com/gabriel-vasile/mimetype)" = 'v1.4.17' && \
         test "$(go -C "$dir" list -m -f '{{.Version}}' github.com/snowflakedb/gosnowflake/v2)" = 'v2.2.0' || exit 1; \
       done \
    && go mod verify && go -C collector mod verify \
    && test "$(go -C collector list -m -f '{{.Version}}' github.com/go-openapi/runtime/server-middleware)" = 'v0.30.0' \
    && go -C collector list -mod=mod -deps -tags 'gore2regex netgo embedalloyui promtail_journal_enabled' . > /tmp/runtime-deps \
    && cp collector/go.mod /tmp/collector.pinned.mod \
    && test "$(go -C collector list -m -f '{{.Version}}' golang.org/x/tools)" = 'v0.52.0' \
    && go -C collector mod download \
    && go -C collector list -mod=mod -deps -test -tags 'gore2regex netgo embedalloyui promtail_journal_enabled' ./... \
         golang.org/x/tools/cmd/goimports golang.org/x/tools/cmd/stringer golang.org/x/tools/go/packages > /tmp/collector-deps \
    && diff -u /tmp/collector.pinned.mod collector/go.mod \
    && make download-beyla \
    && go -C collector mod vendor \
    && go -C collector mod verify \
    && (cd collector/vendor/github.com/burningalchemist/sql_exporter \
        && echo '8ad5e46e4c66e4d3d9e4d7ae102d37ba19ecb66841b24359819e544a0979ba34  drivers.go' | sha256sum -c - \
        && sed -i 's|"github.com/snowflakedb/gosnowflake"|"github.com/snowflakedb/gosnowflake/v2"|' drivers.go \
        && echo '776b9746b8da76b074861882f99dd5ad7ef98637e11372af5fa1fdd1285a0fc7  drivers.go' | sha256sum -c -) \
    && (cd collector/vendor/go.opentelemetry.io/collector/config/confighttp \
        && echo 'd170d4285f2c23611291c084d4648b78bf0c754a233b09eaba9ac00e8809113f  client.go' | sha256sum -c - \
        && echo 'b875d56f20845d706dee519e08f502a5e7f83da6481eca548a83beb72852dc42  server.go' | sha256sum -c - \
        && echo 'd66308d8b3c667962d76fe73109a9372f2951e04321327668cc3ed0e68385c9f  generated_config.go' | sha256sum -c - \
        && git apply --check /out/confighttp-compat.patch.txt \
        && git apply /out/confighttp-compat.patch.txt \
        && gofmt -w client.go server.go generated_config.go \
        && sha256sum client.go server.go generated_config.go > /out/confighttp-compat.sha256.txt) \
    && go -C collector list -mod=vendor -deps -tags 'gore2regex netgo embedalloyui promtail_journal_enabled' . > /tmp/vendor-runtime \
    && grep -Fxq 'github.com/burningalchemist/sql_exporter' /tmp/vendor-runtime \
    && grep -Fxq 'github.com/snowflakedb/gosnowflake/v2' /tmp/vendor-runtime \
    && ! grep -E '^github.com/(docker/docker(/|$)|snowflakedb/gosnowflake$)' /tmp/vendor-runtime \
    && RELEASE_BUILD=1 VERSION=1.19.2-otziv.5 GO_TAGS='netgo embedalloyui promtail_journal_enabled' \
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
    set -ex; go -C collector list -mod=vendor -deps -tags 'gore2regex netgo embedalloyui promtail_journal_enabled' \
      -f '{{.ImportPath}}' . | LC_ALL=C sort -u > /out/alloy.packages.txt \
    && grep -Fxq 'github.com/moby/moby/client' /out/alloy.packages.txt \
    && grep -Fxq 'github.com/grafana/alloy/internal/component/prometheus/exporter/cadvisor' /out/alloy.packages.txt \
    && grep -Fxq 'github.com/burningalchemist/sql_exporter' /out/alloy.packages.txt \
    && awk '$1 == "dep" && $2 == "github.com/snowflakedb/gosnowflake/v2" && $3 == "v2.2.0" { count++ } END { exit count != 1 }' /out/alloy.buildinfo.txt \
    && ! grep -Eq '[[:space:]]github.com/(snowflakedb/gosnowflake|docker/docker)[[:space:]]' /out/alloy.buildinfo.txt \
    && ! grep -Eq '^github.com/docker/docker(/|$)' /out/alloy.packages.txt \
    && ! grep -Eq '^(github.com/docker/docker/daemon|github.com/moby/moby(/v2)?/daemon)(/|$)' /out/alloy.packages.txt \
    && grep -Fxq 'github.com/snowflakedb/gosnowflake/v2' /out/alloy.packages.txt \
    && grep -Fxq 'github.com/grafana/alloy/internal/component/prometheus/exporter/snowflake' /out/alloy.packages.txt \
    && ! grep -Eq '^github.com/(docker/docker|moby/moby(/v2)?)/registry(/|$)' /out/alloy.packages.txt \
    && ! grep -Fxq 'github.com/snowflakedb/gosnowflake' /out/alloy.packages.txt \
    && test "$(wc -l < /out/alloy.packages.txt)" -gt 1000

# Reuse only C72's OS, replacing the executable and its matching build records.
FROM ghcr.io/claidd/otziv-security@sha256:35c84066c65a3c7fc85d2c68d61524aaabef36a431d315b9cf98620d7d311094 AS reviewed

FROM scratch
# /bin is a symlink to /usr/bin. Preserve the link and copy the binary once.
COPY --from=reviewed --exclude=usr/bin/alloy --exclude=usr/share/otziv-build/* / /
COPY --from=closure /out/ /usr/share/otziv-build/
COPY --from=build /src/build/alloy /usr/bin/alloy

LABEL org.opencontainers.image.source="https://github.com/grafana/alloy" \
      org.opencontainers.image.revision="becfd489a7bb459c0496893b555fb87a003296b1" \
      org.opencontainers.image.version="1.19.2-otziv.5" \
      com.otziv.compact.source="sha256:35c84066c65a3c7fc85d2c68d61524aaabef36a431d315b9cf98620d7d311094"
ENV PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
    ALLOY_DEPLOY_MODE="docker"
ENTRYPOINT ["/bin/alloy"]
CMD ["run", "/etc/alloy/config.alloy", "--storage.path=/var/lib/alloy/data"]
