# syntax=docker/dockerfile:1

FROM node:24.22.1-alpine3.24@sha256:06d7adf3e0ef61a13f1d28682726366f97a15aa1888c934d3ecec86c33918b53 AS dependencies
WORKDIR /app
COPY frontend/package*.json frontend/.npmrc ./
COPY shared/client-common /shared/client-common
RUN --mount=type=cache,target=/root/.npm npm ci

FROM node:24.22.1-alpine3.24@sha256:06d7adf3e0ef61a13f1d28682726366f97a15aa1888c934d3ecec86c33918b53 AS build
WORKDIR /app
COPY --from=dependencies /app/node_modules ./node_modules
COPY --from=dependencies /shared/client-common /shared/client-common
COPY frontend/ ./
RUN npm run build -- --configuration production

FROM ghcr.io/claidd/otziv-security@sha256:fa4790a6fb0bce18b555f97ad2f2e2befc1de3c9d51494c3109a41a92781b1d0 AS dev-dependencies
COPY --from=dependencies /app/node_modules /opt/frontend/node_modules
# A changed package or native binary must refresh even a pre-existing dev volume.
RUN set -eu; set -o pipefail; cd /opt/frontend; tar cf - node_modules | sha256sum > dependencies.sha256
COPY frontend/seed-dev-dependencies.sh /usr/local/bin/seed-dev-dependencies.sh
ENTRYPOINT ["/bin/sh","/usr/local/bin/seed-dev-dependencies.sh"]

# Use the same reviewed NGINX runtime as the production ingress.
FROM ghcr.io/claidd/otziv-security@sha256:fa4790a6fb0bce18b555f97ad2f2e2befc1de3c9d51494c3109a41a92781b1d0
RUN nginx -t && nginx -v
COPY infrastructure/nginx/prod.conf /etc/nginx/templates/default.conf.template
# Docker on macOS preserves owner-only modes on static assets (including silent SSO).
COPY --from=build --chmod=u=rwX,go=rX /app/dist/frontend/browser /usr/share/nginx/html
EXPOSE 80 443
