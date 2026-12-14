FROM golang:1.27.4-bookworm@sha256:4fa7c968ba93f1635670522dbb01a2c78150443e1385746924566079f36570ea AS build
SHELL ["/bin/bash", "-o", "pipefail", "-c"]
ENV GOTOOLCHAIN=local GOWORK=off GOMAXPROCS=2 GOMEMLIMIT=2GiB CGO_ENABLED=0 GOAMD64=v2 GOFLAGS=-mod=mod
ADD --checksum=sha256:c354a7495843161a41ad75d96dd4e8f17aabc9a5f439060cf974a57b4ef2ff85 \
    https://codeload.github.com/grafana/tempo/tar.gz/f0f3ed59197bfe9f54f3b0f8015ccca112f9e544 /tmp/source.tar.gz
WORKDIR /src
RUN tar xzf /tmp/source.tar.gz --strip-components=1 && mkdir /out \
    && cp go.mod /out/go.mod.before.txt && cp go.sum /out/go.sum.before.txt
# Use the fixed upstream HTTP and gRPC modules. Retain only the legacy Go
# keepalive fields used by this release's receivers in an isolated vendor tree.
# Keep the verified module cache untouched and ship the exact delta with the binary.
COPY builds/c71-confighttp-keepalive.patch /out/confighttp-compat.patch.txt
RUN echo '2dffe2b382157cd26d35e6bbc516c7ae9050dadf1278e16739a9fad8a08729cf  /out/confighttp-compat.patch.txt' | sha256sum -c -
RUN --mount=type=cache,id=otziv-monitoring-go-mod,target=/go/pkg/mod,sharing=locked \
    --mount=type=cache,id=otziv-monitoring-go-build,target=/root/.cache/go-build,sharing=locked \
    go get github.com/go-jose/go-jose/v4@v4.1.6 google.golang.org/grpc@v1.83.2 github.com/apache/thrift@v0.24.0 golang.org/x/crypto@v0.58.0 golang.org/x/net@v0.62.0 \
    && sed -e 's|github.com/go-jose/go-jose/v4 v4.1.4|github.com/go-jose/go-jose/v4 v4.1.6|' \
       -e 's|google.golang.org/grpc v1.82.1|google.golang.org/grpc v1.83.2|' \
       -e 's|github.com/apache/thrift v0.23.0|github.com/apache/thrift v0.24.0|' \
       -e 's|golang.org/x/crypto v0.53.0|golang.org/x/crypto v0.58.0|' \
       -e 's|github.com/spiffe/go-spiffe/v2 v2.6.0|github.com/spiffe/go-spiffe/v2 v2.7.0|' \
       -e 's|go.opentelemetry.io/contrib/detectors/gcp v1.43.0|go.opentelemetry.io/contrib/detectors/gcp v1.44.0|' \
       -e 's|github.com/GoogleCloudPlatform/opentelemetry-operations-go/detectors/gcp v1.32.0|github.com/GoogleCloudPlatform/opentelemetry-operations-go/detectors/gcp v1.33.0|' \
       -e 's|golang.org/x/net v0.56.0|golang.org/x/net v0.62.0|' \
       -e 's|golang.org/x/sys v0.46.0|golang.org/x/sys v0.49.0|' \
       -e 's|golang.org/x/term v0.44.0|golang.org/x/term v0.47.0|' \
       -e 's|golang.org/x/text v0.39.0|golang.org/x/text v0.43.0|' \
       -e 's|golang.org/x/tools v0.47.0|golang.org/x/tools v0.51.0|' \
       -e 's|golang.org/x/mod v0.37.0|golang.org/x/mod v0.41.0|' \
       -e 's|golang.org/x/sync v0.21.0|golang.org/x/sync v0.24.0|' \
       -e 's|cel.dev/expr v0.25.1|cel.dev/expr v0.25.2|' \
       -e 's|go.opentelemetry.io/otel/sdk v1.43.0|go.opentelemetry.io/otel/sdk v1.44.0|' \
       -e 's|go.opentelemetry.io/otel/sdk/metric v1.43.0|go.opentelemetry.io/otel/sdk/metric v1.44.0|' \
       -e 's|google.golang.org/genproto/googleapis/rpc v0.0.0-20260414002931-afd174a4e478|google.golang.org/genproto/googleapis/rpc v0.0.0-20260526163538-3dc84a4a5aaa|' \
       -e 's|google.golang.org/genproto/googleapis/api v0.0.0-20260414002931-afd174a4e478|google.golang.org/genproto/googleapis/api v0.0.0-20260526163538-3dc84a4a5aaa|' \
       /out/go.mod.before.txt > /tmp/expected \
    && diff -u /tmp/expected go.mod \
    && go get github.com/klauspost/compress@v1.20.3 github.com/go-openapi/swag/yamlutils@v0.28.0 go.opentelemetry.io/collector/config/configgrpc@v1.71.0 go.opentelemetry.io/collector/config/confighttp@v1.71.0 go.opentelemetry.io/collector/receiver/otlpreceiver@v0.165.0 go.opentelemetry.io/otel/sdk/log@v1.47.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc@v0.23.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp@v0.23.0 go.opentelemetry.io/otel/exporters/stdout/stdoutlog@v0.23.0 go.opentelemetry.io/contrib/bridges/otelzap@v0.21.0 \
    && test "$(go list -m -f '{{.Version}}' github.com/klauspost/compress)" = 'v1.20.3' \
    && test "$(go list -m -f '{{.Version}}' github.com/go-openapi/swag/yamlutils)" = 'v0.28.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/collector/config/configgrpc)" = 'v1.71.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/collector/config/confighttp)" = 'v1.71.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/collector/receiver/otlpreceiver)" = 'v0.165.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc)" = 'v0.23.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp)" = 'v0.23.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/otel/exporters/stdout/stdoutlog)" = 'v0.23.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/contrib/bridges/otelzap)" = 'v0.21.0' \
    && test "$(go list -m -f '{{.Version}}' go.opentelemetry.io/otel/sdk/log)" = 'v1.47.0' \
    && cp go.mod /tmp/expected.c71 \
    && go mod verify \
    && cp go.mod /out/go.mod.after.txt && cp go.sum /out/go.sum.after.txt \
    && diff -u /tmp/expected.c71 go.mod \
    && (diff -u /out/go.mod.before.txt /out/go.mod.after.txt > /out/modules.diff.txt || test "$?" -eq 1) \
    && cp LICENSE /out/
# Preserve metadata forwarding and propagate errors from the profile dictionary.
COPY builds/c71-tempo/receiver.patch /out/receiver.patch.txt
COPY builds/tempo-queue-shutdown.patch /out/source.patch.txt
COPY builds/tempo-queue-shutdown_test.go modules/frontend/queue/otziv_shutdown_test.go
RUN --mount=type=cache,id=otziv-monitoring-go-mod,target=/go/pkg/mod,sharing=locked \
    --mount=type=cache,id=otziv-monitoring-go-build,target=/root/.cache/go-build,sharing=locked \
    echo '5978bc9e1d464d9d040b995f94e180bb8043c8542de813eb6ce8103f8630364a  modules/frontend/queue/queue.go' | sha256sum -c - \
    && sha256sum modules/frontend/queue/queue.go > /out/source.before.sha256.txt \
    && git apply --check /out/source.patch.txt && git apply /out/source.patch.txt \
    && gofmt -w modules/frontend/queue/queue.go modules/frontend/queue/otziv_shutdown_test.go \
    && sha256sum modules/frontend/queue/queue.go > /out/source.after.sha256.txt \
    && cp modules/frontend/queue/otziv_shutdown_test.go /out/queue-regression-source.txt \
    && go -C . mod vendor \
    && go -C . mod verify \
    && (cd ./vendor/go.opentelemetry.io/collector/config/confighttp \
        && echo 'd170d4285f2c23611291c084d4648b78bf0c754a233b09eaba9ac00e8809113f  client.go' | sha256sum -c - \
        && echo 'b875d56f20845d706dee519e08f502a5e7f83da6481eca548a83beb72852dc42  server.go' | sha256sum -c - \
        && echo 'd66308d8b3c667962d76fe73109a9372f2951e04321327668cc3ed0e68385c9f  generated_config.go' | sha256sum -c - \
        && git apply --check /out/confighttp-compat.patch.txt \
        && git apply /out/confighttp-compat.patch.txt \
        && gofmt -w client.go server.go generated_config.go \
        && sha256sum client.go server.go generated_config.go > /out/confighttp-compat.sha256.txt) \
    && echo '9843e990560a462c315a546ee73ad2aa7622795dfeb1cf71a4ad963892ee7790  /out/receiver.patch.txt' | sha256sum -c - \
    && echo 'dd9bae0f13a0820e0085cde297dd8e029b2726d1c54b1991cff93f3db5ac8ba3  vendor/github.com/open-telemetry/opentelemetry-collector-contrib/pkg/ottl/contexts/internal/ctxprofilecommon/attributes.go' | sha256sum -c - \
    && echo '8652706b63861e2da8f9f410db6be48f92092a36d8a22629c9d4e43764e9bda8  modules/distributor/receiver/shim.go' | sha256sum -c - \
    && git apply --check /out/receiver.patch.txt && git apply /out/receiver.patch.txt \
    && export GOFLAGS=-mod=vendor \
    && go test -p 2 -count=1 -timeout=90s -v ./modules/frontend/queue | tee /out/queue-tests.txt \
    && CGO_ENABLED=1 go test -race -p 2 -count=5 -run '^TestOtziv' -timeout=60s -v ./modules/frontend/queue | tee /out/queue-race-tests.txt \
    && diff -u /tmp/expected.c71 go.mod \
    && go build -p 2 -trimpath -ldflags '-w -X main.Version=2.10.8-otziv.5 -X main.Revision=f0f3ed59197bfe9f54f3b0f8015ccca112f9e544 -X main.Branch=release-2.10' -o /out/tempo ./cmd/tempo \
    && diff -u /tmp/expected.c71 go.mod \
    && go version -m /out/tempo > /out/tempo.buildinfo.txt
COPY healthprobe /healthprobe
WORKDIR /healthprobe
RUN --mount=type=cache,id=otziv-monitoring-go-build,target=/root/.cache/go-build,sharing=locked \
    go test -count=1 -v ./... && go build -trimpath -ldflags '-s -w' -o /out/http-ready . \
    && go version -m /out/http-ready > /out/http-ready.buildinfo.txt

FROM ghcr.io/claidd/otziv-security@sha256:0f78ae6a2adb786b21bfdc57a3670cf2fee5c892eebf6315b7076f089f64c980
LABEL org.opencontainers.image.source="https://github.com/grafana/tempo" \
      org.opencontainers.image.revision="f0f3ed59197bfe9f54f3b0f8015ccca112f9e544" \
      org.opencontainers.image.version="2.10.8-otziv.5" \
      com.otziv.security.patch="go-jose/v4 4.1.6; Go1.27.4; grpc1.83.2; thrift0.24.0; xcrypto0.58.0; x/net0.62.0; exact required transitive versions; request queue drain patch; loopback HTTP200 readiness"
COPY --from=build /out/tempo /tempo
COPY --from=build /out/http-ready /usr/bin/http-ready
COPY --from=build /out/*.txt /out/LICENSE /usr/share/otziv-build/
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=12 CMD ["/usr/bin/http-ready", "http://127.0.0.1:3200/ready"]
LABEL com.otziv.security.c71="github.com/klauspost/compress@v1.20.3 github.com/go-openapi/swag/yamlutils@v0.28.0 go.opentelemetry.io/collector/config/configgrpc@v1.71.0 go.opentelemetry.io/collector/config/confighttp@v1.71.0 go.opentelemetry.io/collector/receiver/otlpreceiver@v0.165.0 go.opentelemetry.io/otel/sdk/log@v1.47.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploggrpc@v0.23.0 go.opentelemetry.io/otel/exporters/otlp/otlplog/otlploghttp@v0.23.0 go.opentelemetry.io/otel/exporters/stdout/stdoutlog@v0.23.0 go.opentelemetry.io/contrib/bridges/otelzap@v0.21.0"

LABEL com.otziv.security.c71-compat="confighttp v1.71.0 plus Go keepalive aliases, patch sha256:2dffe2b382157cd26d35e6bbc516c7ae9050dadf1278e16739a9fad8a08729cf"
