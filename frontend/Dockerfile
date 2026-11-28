# syntax=docker/dockerfile:1

FROM node:24.22.1-alpine3.24@sha256:06d7adf3e0ef61a13f1d28682726366f97a15aa1888c934d3ecec86c33918b53 AS build
WORKDIR /app
COPY frontend/package*.json frontend/.npmrc ./
COPY shared/client-common /shared/client-common
RUN --mount=type=cache,target=/root/.npm npm ci
COPY frontend/ ./
RUN npm run build -- --configuration production

# Use the same reviewed NGINX runtime as the production ingress.
FROM ghcr.io/claidd/otziv-security@sha256:71aa4a8ed8112fa32ba2aba2b5ffaefeca62b5ce8963852d9e96e6bba8993407
RUN nginx -t && nginx -v
COPY infrastructure/nginx/prod.conf /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist/frontend/browser /usr/share/nginx/html
EXPOSE 80 443
