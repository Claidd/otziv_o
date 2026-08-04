# syntax=docker/dockerfile:1

FROM node:24-alpine@sha256:f70403e87646dc51b45295f4b8b70cdad0b63d2297c4c9899119b03f7af7a6b3 AS build
WORKDIR /app
COPY frontend/package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY frontend/ ./
ARG OTZIV_GIT_REVISION=unknown
ARG OTZIV_RUM_SAMPLE_RATE=0
RUN npm run build -- --configuration production \
    && node scripts/inject-rum-metadata.mjs \
        --file dist/frontend/browser/index.html

FROM nginx:1.27-alpine@sha256:65645c7bb6a0661892a8b03b89d0743208a18dd2f3f17a54ef4b76fb8e2f2a10
COPY infrastructure/nginx/prod.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist/frontend/browser /usr/share/nginx/html
EXPOSE 80 443
