# syntax=docker/dockerfile:1
FROM golang:1.27.5-bookworm@sha256:d545147393d9f53226bb60624f0f53a6173493c9d3eb456ec800e15b9152036e AS gosu
WORKDIR /src

# Rebuild the same reviewed, unmodified gosu 1.19 source with Go 1.27.5.
ADD --checksum=sha256:33d7537d588ea49458b9509bcf4554bdf5ceacc66da71e5caa1058ea3b689c3b \
    https://codeload.github.com/tianon/gosu/tar.gz/6456aaa0f3c854d199d0f037f068eb97515b7513 /source.tar.gz
RUN tar -xzf /source.tar.gz --strip-components=1 -C /src
ENV CGO_ENABLED=0 GOTOOLCHAIN=local
RUN test "$(go version)" = 'go version go1.27.5 linux/amd64' \
    && go build -mod=readonly -trimpath -buildvcs=false -ldflags=-w -o /gosu . \
    && go version -m /gosu | grep -F 'go1.27.5'

# C71 is the accepted PostgreSQL 17.12 runtime.
# Only the gosu executable changes in this derivative.
FROM ghcr.io/claidd/otziv-security@sha256:c1529c5114b4cee03950f92b764b1be7d938eac4cc3db23b6ac9cee08eda42fb
COPY --from=gosu /gosu /usr/local/bin/gosu
COPY --from=gosu /src/LICENSE /usr/local/share/doc/gosu/LICENSE
LABEL com.otziv.gosu.source="https://github.com/tianon/gosu/tree/6456aaa0f3c854d199d0f037f068eb97515b7513" \
      com.otziv.gosu.source-sha256="33d7537d588ea49458b9509bcf4554bdf5ceacc66da71e5caa1058ea3b689c3b" \
      com.otziv.gosu.go="1.27.5" \
      com.otziv.security.proof="postgres-c72-gosu-go1275"
RUN gosu --version && test "$(gosu nobody id -u)" = 65534 && postgres --version
