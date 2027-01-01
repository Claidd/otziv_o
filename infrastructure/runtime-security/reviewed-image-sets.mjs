import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile, realpath } from 'node:fs/promises';
import { isAbsolute, relative, resolve, sep } from 'node:path';
import { C26_POLICY, C75_POLICY } from './keycloak-runtime-dependencies.mjs';
import { OVERLAYS, overlayReleaseSets } from './os-package-overlay-registry.mjs';

export const BASELINE_MANIFEST_SHA256 = 'd48bdb7d6d869cde5d6f1a7b089491765e3eeaf46e0b0b6bb51b7719b38d3ef2';
const BASELINE_PATH = 'infrastructure/runtime-security/reviewed-images.json';
const C12_PATH = 'infrastructure/runtime-security/reviewed-images-c12-phpmyadmin.json';
const C12_CONTEXT = 'infrastructure/runtime-security/builds/phpmyadmin-alpine';
const EXPLICIT_RELEASE_SETS = {
  'c42-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c42-mysql.json', context: 'infrastructure/runtime-security/builds/c42-mysql', dockerfile: 'infrastructure/runtime-security/builds/c42-mysql/Dockerfile' },
  'c46-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c46-mysql.json', context: 'infrastructure/runtime-security/builds/c46-mysql', dockerfile: 'infrastructure/runtime-security/builds/c46-mysql/Dockerfile' },
  'c41-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c41-nginx.json', context: 'infrastructure/runtime-security/builds/c41-nginx', dockerfile: 'infrastructure/runtime-security/builds/c41-nginx/Dockerfile' },
  'c41-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c41-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c41-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c41-phpmyadmin/Dockerfile' },
  'c47-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c47-nginx.json', context: 'infrastructure/runtime-security/builds/c47-nginx', dockerfile: 'infrastructure/runtime-security/builds/c47-nginx/Dockerfile' },
  'c47-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c47-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c47-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c47-phpmyadmin/Dockerfile' },
  'c41-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c41-grafana.json', context: 'infrastructure/runtime-security/builds/c41-grafana', dockerfile: 'infrastructure/runtime-security/builds/c41-grafana/Dockerfile' },
  'c40-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c40-nginx.json', context: 'infrastructure/runtime-security/builds/c40-nginx', dockerfile: 'infrastructure/runtime-security/builds/c40-nginx/Dockerfile' },
  'c40-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c40-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c40-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c40-phpmyadmin/Dockerfile' },
  'c40-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c40-grafana.json', context: 'infrastructure/runtime-security/builds/c40-grafana', dockerfile: 'infrastructure/runtime-security/builds/c40-grafana/Dockerfile' },
  'c40-node': { component: 'node', path: 'infrastructure/runtime-security/reviewed-images-c40-node.json', context: 'infrastructure/runtime-security/builds/c40-node', dockerfile: 'infrastructure/runtime-security/builds/c40-node/Dockerfile' },
  'c34-certbot': { component: 'certbot', path: 'infrastructure/runtime-security/reviewed-images-c34-certbot.json', context: 'infrastructure/runtime-security/builds/c34-certbot', dockerfile: 'infrastructure/runtime-security/builds/c34-certbot/Dockerfile' },
  'c25-certbot': { component: 'certbot', path: 'infrastructure/runtime-security/reviewed-images-c25-certbot.json', context: 'infrastructure/runtime-security/builds/c25-certbot', dockerfile: 'infrastructure/runtime-security/builds/c25-certbot/Dockerfile' },

  'c21-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c21-mysql.json',
    context: 'infrastructure/runtime-security/builds/mysql-c21', dockerfile: 'infrastructure/runtime-security/builds/mysql-c21/Dockerfile' },
  'c18-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c18-mysql.json',
    context: 'infrastructure/runtime-security/builds/mysql-c18', dockerfile: 'infrastructure/runtime-security/builds/mysql-c18/Dockerfile' },
  'c17-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c17-mysql.json',
    context: 'infrastructure/mysql', dockerfile: 'infrastructure/mysql/Dockerfile' },
  'c12-phpmyadmin': { component: 'phpmyadmin', path: C12_PATH, context: C12_CONTEXT, dockerfile: C12_CONTEXT + '/Dockerfile' },
  'c14-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c14-mc.json',
    context: 'infrastructure/runtime-security/builds/minio', dockerfile: 'infrastructure/runtime-security/builds/minio/mc.Dockerfile' },
  // Keep the historical service identity while replacing its local S3 implementation.
  'c14-local-s3': { component: 'minio', path: 'infrastructure/runtime-security/reviewed-images-c14-local-s3.json',
    context: 'infrastructure/runtime-security/builds/versity-c14', dockerfile: 'infrastructure/runtime-security/builds/versity-c14/Dockerfile' },
  'c14-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c14-postgres.json',
    context: 'infrastructure/runtime-security/builds/postgres-c14', dockerfile: 'infrastructure/runtime-security/builds/postgres-c14/Dockerfile' },
  'c16-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c16-postgres.json',
    context: 'infrastructure/runtime-security/builds/postgres-c16', dockerfile: 'infrastructure/runtime-security/builds/postgres-c16/Dockerfile' },
  'c14-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c14-keycloak.json',
    context: 'infrastructure/keycloak/security-generation/c14-migration-fix',
    dockerfile: 'infrastructure/keycloak/security-generation/c14-migration-fix/Dockerfile' },
  'c15-prometheus': { component: 'prometheus', path: 'infrastructure/runtime-security/reviewed-images-c15-prometheus.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/Prometheus.Dockerfile' },
  'c15-loki': { component: 'loki', path: 'infrastructure/runtime-security/reviewed-images-c15-loki.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/Loki.Dockerfile' },
  'c15-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c15-alloy.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/Alloy.Dockerfile' },
  'c15-tempo': { component: 'tempo', path: 'infrastructure/runtime-security/reviewed-images-c15-tempo.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/Tempo.Dockerfile' },
  'c15-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c15-grafana.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/Grafana.Dockerfile' },
  'c15-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c15-keycloak.json', context: 'infrastructure/keycloak/security-generation/c15-netty', dockerfile: 'infrastructure/keycloak/security-generation/c15-netty/Dockerfile' },
  'c19-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c19-keycloak.json',
    context: 'infrastructure/keycloak/security-generation/c19-bouncycastle', dockerfile: 'infrastructure/keycloak/security-generation/c19-bouncycastle/Dockerfile' },
  'c15-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c15-mc.json', context: 'infrastructure/runtime-security/builds/mc-c15', dockerfile: 'infrastructure/runtime-security/builds/mc-c15/mc.Dockerfile' },
  'c20-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c20-mc.json',
    context: 'infrastructure/runtime-security/builds/mc-c20', dockerfile: 'infrastructure/runtime-security/builds/mc-c20/Dockerfile' },
  'c22-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c22-nginx.json', context: 'infrastructure/runtime-security/builds/c22-nginx', dockerfile: 'infrastructure/runtime-security/builds/c22-nginx/Dockerfile' },
  'c22-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c22-mysql.json', context: 'infrastructure/runtime-security/builds/c22-mysql', dockerfile: 'infrastructure/runtime-security/builds/c22-mysql/Dockerfile' },
  'c30-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c30-mysql.json', context: 'infrastructure/runtime-security/builds/c30-mysql', dockerfile: 'infrastructure/runtime-security/builds/c30-mysql/Dockerfile' },
  'c37-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c37-mysql.json', context: 'infrastructure/runtime-security/builds/c37-mysql', dockerfile: 'infrastructure/runtime-security/builds/c37-mysql/Dockerfile' },
  'c22-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c22-keycloak.json', context: 'infrastructure/runtime-security/builds/c22-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c22-keycloak/Dockerfile' },
  'c22-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c22-mc.json', context: 'infrastructure/runtime-security/builds/c22-mc', dockerfile: 'infrastructure/runtime-security/builds/c22-mc/Dockerfile' },
  'c22-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c22-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c22-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c22-phpmyadmin/Dockerfile' },
  'c23-node': { component: 'node', path: 'infrastructure/runtime-security/reviewed-images-c23-node.json', context: 'infrastructure/runtime-security/builds/c23-node', dockerfile: 'infrastructure/runtime-security/builds/c23-node/Dockerfile' },
  'c23-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c23-postgres.json', context: 'infrastructure/runtime-security/builds/c23-postgres', dockerfile: 'infrastructure/runtime-security/builds/c23-postgres/Dockerfile' },
  'c23-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c23-keycloak.json', context: 'infrastructure/runtime-security/builds/c23-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c23-keycloak/Dockerfile' },
  'c23-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c23-alloy.json', context: 'infrastructure/runtime-security/builds/c23-alloy', dockerfile: 'infrastructure/runtime-security/builds/c23-alloy/Dockerfile' },
  'c24-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c24-keycloak.json', context: 'infrastructure/runtime-security/builds/c24-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c24-keycloak/Dockerfile' },
  'c26-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c26-keycloak.json', context: 'infrastructure/runtime-security/builds/c26-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c26-keycloak/Dockerfile' },
  'c35-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c35-keycloak.json', context: 'infrastructure/runtime-security/builds/c35-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c35-keycloak/Dockerfile' },
  'c26-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c26-nginx.json', context: 'infrastructure/runtime-security/builds/c26-nginx', dockerfile: 'infrastructure/runtime-security/builds/c26-nginx/Dockerfile' },
  'c28-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c28-nginx.json', context: 'infrastructure/runtime-security/builds/c28-nginx', dockerfile: 'infrastructure/runtime-security/builds/c28-nginx/Dockerfile' },
  'c31-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c31-nginx.json', context: 'infrastructure/runtime-security/builds/c31-nginx', dockerfile: 'infrastructure/runtime-security/builds/c31-nginx/Dockerfile' },
  'c38-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c38-nginx.json', context: 'infrastructure/runtime-security/builds/c38-nginx', dockerfile: 'infrastructure/runtime-security/builds/c38-nginx/Dockerfile' },
  'c29-dozzle': { component: 'dozzle', path: 'infrastructure/runtime-security/reviewed-images-c29-dozzle.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c29-dozzle/Dockerfile' },
  'c29-prometheus': { component: 'prometheus', path: 'infrastructure/runtime-security/reviewed-images-c29-prometheus.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c29-prometheus/Dockerfile' },
  'c29-loki': { component: 'loki', path: 'infrastructure/runtime-security/reviewed-images-c29-loki.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c29-loki/Dockerfile' },
  'c29-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c29-alloy.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c29-alloy/Dockerfile' },
  'c29-tempo': { component: 'tempo', path: 'infrastructure/runtime-security/reviewed-images-c29-tempo.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c29-tempo/Dockerfile' },
  'c29-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c29-grafana.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c29-grafana/Dockerfile' },
  'c30-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c30-grafana.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c30-grafana/Dockerfile' },
  'c29-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c29-mc.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c29-mc/Dockerfile' },
  'c33-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c33-mc.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c33-mc/Dockerfile' },
  'c29-local-s3': { component: 'minio', path: 'infrastructure/runtime-security/reviewed-images-c29-local-s3.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c29-local-s3/Dockerfile' },
  'c26-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c26-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c26-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c26-phpmyadmin/Dockerfile' },
  'c27-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c27-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c27-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c27-phpmyadmin/Dockerfile' },
  'c31-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c31-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c31-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c31-phpmyadmin/Dockerfile' },
  'c32-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c32-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c32-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c32-phpmyadmin/Dockerfile' },
  'c39-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c39-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c39-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c39-phpmyadmin/Dockerfile' },
  // C36 rebuilds currently activated Go services with Go 1.27.3. Historical
  // default lookup stays stable until each new candidate has proof and activation.
  'c36-dozzle': { component: 'dozzle', path: 'infrastructure/runtime-security/reviewed-images-c36-dozzle.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c36-dozzle/Dockerfile' },
  'c36-prometheus': { component: 'prometheus', path: 'infrastructure/runtime-security/reviewed-images-c36-prometheus.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c36-prometheus/Dockerfile' },
  'c36-loki': { component: 'loki', path: 'infrastructure/runtime-security/reviewed-images-c36-loki.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c36-loki/Dockerfile' },
  'c36-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c36-alloy.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c36-alloy/Dockerfile' },
  'c36-tempo': { component: 'tempo', path: 'infrastructure/runtime-security/reviewed-images-c36-tempo.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c36-tempo/Dockerfile' },
  'c36-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c36-grafana.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c36-grafana/Dockerfile' },
  'c36-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c36-mc.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c36-mc/Dockerfile' },
  'c36-minio': { component: 'minio', path: 'infrastructure/runtime-security/reviewed-images-c36-minio.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c36-local-s3/Dockerfile' },
  'c36-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c36-postgres.json', context: 'infrastructure/runtime-security/builds/c36-postgres', dockerfile: 'infrastructure/runtime-security/builds/c36-postgres/Dockerfile' },
  // Keep implicit historical lookup stable; current publications use explicit manifests.
  'c44-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c44-grafana.json', context: 'infrastructure/runtime-security/builds/c44-grafana', dockerfile: 'infrastructure/runtime-security/builds/c44-grafana/Dockerfile' },
  'c45-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c45-keycloak.json', context: 'infrastructure/runtime-security/builds/c45-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c45-keycloak/Dockerfile' },
  // C48 changes only the official Ubuntu apt packages of the accepted C45 issuer and C43 Alloy.
  'c48-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c48-keycloak.json', context: 'infrastructure/runtime-security/builds/c48-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c48-keycloak/Dockerfile' },
  'c48-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c48-alloy.json', context: 'infrastructure/runtime-security/builds/c48-alloy', dockerfile: 'infrastructure/runtime-security/builds/c48-alloy/Dockerfile' },
  'c43-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c43-keycloak.json', context: 'infrastructure/runtime-security/builds/c43-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c43-keycloak/Dockerfile' },
  'c43-tempo': { component: 'tempo', path: 'infrastructure/runtime-security/reviewed-images-c43-tempo.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c43-tempo/Dockerfile' },
  'c43-loki': { component: 'loki', path: 'infrastructure/runtime-security/reviewed-images-c43-loki.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c43-loki/Dockerfile' },
  'c43-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c43-alloy.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c43-alloy/Dockerfile' },
  'c43-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c43-grafana.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c43-grafana/Dockerfile' },
  // C49 adds only the official Alpine zlib 1.3.2-r1 (CVE-2026-85091) to the accepted images;
  // phpMyAdmin also takes the official symfony/expression-language v5.4.54 parser (CVE-2026-109449).
  'c49-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c49-nginx.json', context: 'infrastructure/runtime-security/builds/c49-nginx', dockerfile: 'infrastructure/runtime-security/builds/c49-nginx/Dockerfile' },
  'c49-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c49-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c49-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c49-phpmyadmin/Dockerfile' },
  'c49-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c49-grafana.json', context: 'infrastructure/runtime-security/builds/c49-grafana', dockerfile: 'infrastructure/runtime-security/builds/c49-grafana/Dockerfile' },
  'c49-minio': { component: 'minio', path: 'infrastructure/runtime-security/reviewed-images-c49-minio.json', context: 'infrastructure/runtime-security/builds/c49-minio', dockerfile: 'infrastructure/runtime-security/builds/c49-minio/Dockerfile' },
  'c49-certbot': { component: 'certbot', path: 'infrastructure/runtime-security/reviewed-images-c49-certbot.json', context: 'infrastructure/runtime-security/builds/c49-certbot', dockerfile: 'infrastructure/runtime-security/builds/c49-certbot/Dockerfile' },
  // C50 fixes musl CVE-2026-107891 and rebuilds Go programs with x/net v0.62.0.
  'c50-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c50-nginx.json', context: 'infrastructure/runtime-security/builds/c50-nginx', dockerfile: 'infrastructure/runtime-security/builds/c50-nginx/Dockerfile' },
  'c50-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c50-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c50-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c50-phpmyadmin/Dockerfile' },
  'c50-certbot': { component: 'certbot', path: 'infrastructure/runtime-security/reviewed-images-c50-certbot.json', context: 'infrastructure/runtime-security/builds/c50-certbot', dockerfile: 'infrastructure/runtime-security/builds/c50-certbot/Dockerfile' },
  'c50-prometheus': { component: 'prometheus', path: 'infrastructure/runtime-security/reviewed-images-c50-prometheus.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c50-prometheus/Dockerfile' },
  'c50-loki': { component: 'loki', path: 'infrastructure/runtime-security/reviewed-images-c50-loki.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c50-loki/Dockerfile' },
  'c50-tempo': { component: 'tempo', path: 'infrastructure/runtime-security/reviewed-images-c50-tempo.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c50-tempo/Dockerfile' },
  'c50-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c50-alloy.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c50-alloy/Dockerfile' },
  'c50-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c50-grafana.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c50-grafana/Dockerfile' },
  'c50-dozzle': { component: 'dozzle', path: 'infrastructure/runtime-security/reviewed-images-c50-dozzle.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c50-dozzle/Dockerfile' },
  'c50-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c50-mc.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c50-mc/Dockerfile' },
  'c50-minio': { component: 'minio', path: 'infrastructure/runtime-security/reviewed-images-c50-minio.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c50-minio/Dockerfile' },
  // C51 overlays only the official Debian zlib1g fix (CVE-2026-76844, CVE-2026-85091) on the accepted C36 PostgreSQL.
  'c51-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c51-postgres.json', context: 'infrastructure/runtime-security/builds/c51-postgres', dockerfile: 'infrastructure/runtime-security/builds/c51-postgres/Dockerfile' },
  // C52 adds only the official Alpine libxslt 1.1.43-r4 (CVE-2026-87636, CVE-2026-9947) to the accepted C50 nginx.
  'c52-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c52-nginx.json', context: 'infrastructure/runtime-security/builds/c52-nginx', dockerfile: 'infrastructure/runtime-security/builds/c52-nginx/Dockerfile' },
  // C53 adds only the official Alpine apache2 2.4.71-r0 (CVE-2026-119618) to the accepted C50 phpMyAdmin.
  'c53-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c53-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c53-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c53-phpmyadmin/Dockerfile' },
  'c54-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c54-postgres.json', context: 'infrastructure/runtime-security/builds/postgres-17.12', dockerfile: 'infrastructure/runtime-security/builds/postgres-17.12/Dockerfile' },
  // New candidates use explicit manifests; historical implicit lookup remains stable.
  'c55-prometheus': { component: 'prometheus', path: 'infrastructure/runtime-security/reviewed-images-c55-prometheus.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c55-prometheus/Dockerfile' },
  'c55-loki': { component: 'loki', path: 'infrastructure/runtime-security/reviewed-images-c55-loki.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c55-loki/Dockerfile' },
  'c55-tempo': { component: 'tempo', path: 'infrastructure/runtime-security/reviewed-images-c55-tempo.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c55-tempo/Dockerfile' },
  'c55-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c55-alloy.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c55-alloy/Dockerfile' },
  'c55-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c55-grafana.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c55-grafana/Dockerfile' },
  'c55-dozzle': { component: 'dozzle', path: 'infrastructure/runtime-security/reviewed-images-c55-dozzle.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c55-dozzle/Dockerfile' },
  'c55-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c55-mc.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c55-mc/Dockerfile' },
  'c55-minio': { component: 'minio', path: 'infrastructure/runtime-security/reviewed-images-c55-minio.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c55-minio/Dockerfile' },
  'c56-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c56-mysql.json', context: 'infrastructure/runtime-security/builds/c56-mysql', dockerfile: 'infrastructure/runtime-security/builds/c56-mysql/Dockerfile' },
  'c57-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c57-mysql.json', context: 'infrastructure/runtime-security/builds/c57-mysql', dockerfile: 'infrastructure/runtime-security/builds/c57-mysql/Dockerfile' },
  'c60-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c60-mysql.json', context: 'infrastructure/runtime-security/builds/c60-mysql', dockerfile: 'infrastructure/runtime-security/builds/c60-mysql/Dockerfile' },
  'c62-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c62-mysql.json', context: 'infrastructure/runtime-security/builds/c62-mysql', dockerfile: 'infrastructure/runtime-security/builds/c62-mysql/Dockerfile' },
  'c63-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c63-mysql.json', context: 'infrastructure/runtime-security/builds/c63-mysql', dockerfile: 'infrastructure/runtime-security/builds/c63-mysql/Dockerfile' },
  'c61-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c61-nginx.json', context: 'infrastructure/runtime-security/builds/c61-nginx', dockerfile: 'infrastructure/runtime-security/builds/c61-nginx/Dockerfile' },
  'c61-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c61-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c61-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c61-phpmyadmin/Dockerfile' },
  'c59-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c59-nginx.json', context: 'infrastructure/runtime-security/builds/c59-nginx', dockerfile: 'infrastructure/runtime-security/builds/c59-nginx/Dockerfile' },
  'c58-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c58-postgres.json', context: 'infrastructure/runtime-security/builds/c58-postgres', dockerfile: 'infrastructure/runtime-security/builds/c58-postgres/Dockerfile' },
  'c64-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c64-postgres.json', context: 'infrastructure/runtime-security/builds/c64-postgres', dockerfile: 'infrastructure/runtime-security/builds/c64-postgres/Dockerfile' },
  'c69-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c69-postgres.json', context: 'infrastructure/runtime-security/builds/c69-postgres', dockerfile: 'infrastructure/runtime-security/builds/c69-postgres/Dockerfile' },
  'c65-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c65-nginx.json', context: 'infrastructure/runtime-security/builds/c65-nginx', dockerfile: 'infrastructure/runtime-security/builds/c65-nginx/Dockerfile' },
  'c65-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c65-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c65-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c65-phpmyadmin/Dockerfile' },
  'c66-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c66-keycloak.json',
    context: 'infrastructure/keycloak/security-generation', dockerfile: 'infrastructure/keycloak/security-generation/Dockerfile.passkeys' },
  'c67-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c67-mysql.json', context: 'infrastructure/runtime-security/builds/c67-mysql', dockerfile: 'infrastructure/runtime-security/builds/c67-mysql/Dockerfile' },
  // C68 adds only the official Alpine busybox and OpenSSL packages (CVE-2026-140044, CVE-2026-107494,
  // CVE-2026-124709) to the active reviewed image of each component.
  'c68-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c68-nginx.json', context: 'infrastructure/runtime-security/builds/c68-nginx', dockerfile: 'infrastructure/runtime-security/builds/c68-nginx/Dockerfile' },
  'c68-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c68-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c68-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c68-phpmyadmin/Dockerfile' },
  'c68-minio': { component: 'minio', path: 'infrastructure/runtime-security/reviewed-images-c68-minio.json', context: 'infrastructure/runtime-security/builds/c68-minio', dockerfile: 'infrastructure/runtime-security/builds/c68-minio/Dockerfile' },
  'c68-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c68-mc.json', context: 'infrastructure/runtime-security/builds/c68-mc', dockerfile: 'infrastructure/runtime-security/builds/c68-mc/Dockerfile' },
  'c68-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c68-grafana.json', context: 'infrastructure/runtime-security/builds/c68-grafana', dockerfile: 'infrastructure/runtime-security/builds/c68-grafana/Dockerfile' },
  'c68-certbot': { component: 'certbot', path: 'infrastructure/runtime-security/reviewed-images-c68-certbot.json', context: 'infrastructure/runtime-security/builds/c68-certbot', dockerfile: 'infrastructure/runtime-security/builds/c68-certbot/Dockerfile' },
  'c68-node': { component: 'node', path: 'infrastructure/runtime-security/reviewed-images-c68-node.json', context: 'infrastructure/runtime-security/builds/c68-node', dockerfile: 'infrastructure/runtime-security/builds/c68-node/Dockerfile' },
  'c70-node': { component: 'node', path: 'infrastructure/runtime-security/reviewed-images-c70-node.json', context: 'infrastructure/runtime-security/builds/c70-node', dockerfile: 'infrastructure/runtime-security/builds/c70-node/Dockerfile' },
  'c71-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c71-alloy.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c71-alloy/Dockerfile' },
  'c71-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c71-grafana.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c71-grafana/Dockerfile' },
  'c71-loki': { component: 'loki', path: 'infrastructure/runtime-security/reviewed-images-c71-loki.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c71-loki/Dockerfile' },
  'c71-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c71-mc.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c71-mc/Dockerfile' },
  'c71-minio': { component: 'minio', path: 'infrastructure/runtime-security/reviewed-images-c71-minio.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c71-minio/Dockerfile' },
  'c71-prometheus': { component: 'prometheus', path: 'infrastructure/runtime-security/reviewed-images-c71-prometheus.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c71-prometheus/Dockerfile' },
  'c71-tempo': { component: 'tempo', path: 'infrastructure/runtime-security/reviewed-images-c71-tempo.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c71-tempo/Dockerfile' },
  'c71-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c71-keycloak.json', context: 'infrastructure/runtime-security/builds/c71-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c71-keycloak/Dockerfile' },
  'c74-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c74-keycloak.json', context: 'infrastructure/runtime-security/builds/c74-keycloak', dockerfile: 'infrastructure/runtime-security/builds/c74-keycloak/Dockerfile' },
  'c71-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c71-mysql.json', context: 'infrastructure/runtime-security/builds/c71-mysql', dockerfile: 'infrastructure/runtime-security/builds/c71-mysql/Dockerfile' },
  'c71-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c71-postgres.json', context: 'infrastructure/runtime-security/builds/c71-postgres', dockerfile: 'infrastructure/runtime-security/builds/c71-postgres/Dockerfile' },
  'c71-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c71-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c71-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c71-phpmyadmin/Dockerfile' },
  'c72-tempo': { component: 'tempo', path: 'infrastructure/runtime-security/reviewed-images-c72-tempo.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c72-tempo/Dockerfile' },
  'c72-prometheus': { component: 'prometheus', path: 'infrastructure/runtime-security/reviewed-images-c72-prometheus.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c72-prometheus/Dockerfile' },
  'c72-postgres': { component: 'postgres', path: 'infrastructure/runtime-security/reviewed-images-c72-postgres.json', context: 'infrastructure/runtime-security/builds/c72-postgres', dockerfile: 'infrastructure/runtime-security/builds/c72-postgres/Dockerfile' },
  'c72-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c72-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c72-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c72-phpmyadmin/Dockerfile' },
  'c72-node': { component: 'node', path: 'infrastructure/runtime-security/reviewed-images-c72-node.json', context: 'infrastructure/runtime-security/builds/c72-node', dockerfile: 'infrastructure/runtime-security/builds/c72-node/Dockerfile' },
  'c72-nginx': { component: 'nginx', path: 'infrastructure/runtime-security/reviewed-images-c72-nginx.json', context: 'infrastructure/runtime-security/builds/c72-nginx', dockerfile: 'infrastructure/runtime-security/builds/c72-nginx/Dockerfile' },
  'c72-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c72-mysql.json', context: 'infrastructure/runtime-security/builds/c72-mysql', dockerfile: 'infrastructure/runtime-security/builds/c72-mysql/Dockerfile' },
  'c73-mysql': { component: 'mysql', path: 'infrastructure/runtime-security/reviewed-images-c73-mysql.json', context: 'infrastructure/runtime-security/builds/c73-mysql', dockerfile: 'infrastructure/runtime-security/builds/c73-mysql/Dockerfile' },
  'c72-minio': { component: 'minio', path: 'infrastructure/runtime-security/reviewed-images-c72-minio.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c72-minio/Dockerfile' },
  'c72-mc': { component: 'mc', path: 'infrastructure/runtime-security/reviewed-images-c72-mc.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c72-mc/Dockerfile' },
  'c72-loki': { component: 'loki', path: 'infrastructure/runtime-security/reviewed-images-c72-loki.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c72-loki/Dockerfile' },
  'c72-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c72-grafana.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c72-grafana/Dockerfile' },
  'c72-dozzle': { component: 'dozzle', path: 'infrastructure/runtime-security/reviewed-images-c72-dozzle.json', context: 'infrastructure/runtime-security/builds/c72-dozzle', dockerfile: 'infrastructure/runtime-security/builds/c72-dozzle/Dockerfile' },
  'c72-certbot': { component: 'certbot', path: 'infrastructure/runtime-security/reviewed-images-c72-certbot.json', context: 'infrastructure/runtime-security/builds/c72-certbot', dockerfile: 'infrastructure/runtime-security/builds/c72-certbot/Dockerfile' },
  'c72-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c72-alloy.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c72-alloy/Dockerfile' },
  'c77-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c77-alloy.json', context: 'infrastructure/runtime-security', dockerfile: 'infrastructure/runtime-security/builds/c77-alloy/Dockerfile' },
  'c76-grafana': { component: 'grafana', path: 'infrastructure/runtime-security/reviewed-images-c76-grafana.json', context: 'infrastructure/runtime-security/builds/compact-grafana', dockerfile: 'infrastructure/runtime-security/builds/compact-grafana/Dockerfile' },
  'c78-prometheus': { component: 'prometheus', path: 'infrastructure/runtime-security/reviewed-images-c78-prometheus.json', context: 'infrastructure/runtime-security/builds/compact-prometheus', dockerfile: 'infrastructure/runtime-security/builds/compact-prometheus/Dockerfile' },
  'c78-loki': { component: 'loki', path: 'infrastructure/runtime-security/reviewed-images-c78-loki.json', context: 'infrastructure/runtime-security/builds/compact-loki', dockerfile: 'infrastructure/runtime-security/builds/compact-loki/Dockerfile' },
  'c78-tempo': { component: 'tempo', path: 'infrastructure/runtime-security/reviewed-images-c78-tempo.json', context: 'infrastructure/runtime-security/builds/compact-tempo', dockerfile: 'infrastructure/runtime-security/builds/compact-tempo/Dockerfile' },
  'c76-alloy': { component: 'alloy', path: 'infrastructure/runtime-security/reviewed-images-c76-alloy.json', context: 'infrastructure/runtime-security/builds/compact-alloy', dockerfile: 'infrastructure/runtime-security/builds/compact-alloy/Dockerfile' },
  'c75-certbot': { component: 'certbot', path: 'infrastructure/runtime-security/reviewed-images-c75-certbot.json', context: 'infrastructure/runtime-security/builds/c75-certbot', dockerfile: 'infrastructure/runtime-security/builds/c75-certbot/Dockerfile' },
  'c75-phpmyadmin': { component: 'phpmyadmin', path: 'infrastructure/runtime-security/reviewed-images-c75-phpmyadmin.json', context: 'infrastructure/runtime-security/builds/c75-phpmyadmin', dockerfile: 'infrastructure/runtime-security/builds/c75-phpmyadmin/Dockerfile' },
  'c75-keycloak': { component: 'keycloak', path: 'infrastructure/runtime-security/reviewed-images-c75-keycloak.json', context: 'infrastructure/keycloak/security-generation', dockerfile: 'infrastructure/keycloak/security-generation/Dockerfile.c75' },
};
// Later official OS package overlays are registered data (os-package-overlays.json).
const RELEASE_SETS = Object.freeze({ ...EXPLICIT_RELEASE_SETS, ...overlayReleaseSets(EXPLICIT_RELEASE_SETS) });
// These two local-stack dependencies were absent from the immutable C7 manifest.
// Keep their original pins and service coverage explicit when adding publication.
export function supplementalReviewedSources() {
  return [
    { component: 'mc', sourceBeforeRef: 'minio/mc@sha256:aead63c77f9db9107f1696fb08ecb0faeda23729cde94b0f663edf4fe09728e3',
      defaultReferencesBefore: [{ path: 'compose.prod-local.yaml', service: 'minio-init' }] },
    { component: 'minio', sourceBeforeRef: 'minio/minio@sha256:a1ea29fa28355559ef137d71fc570e508a214ec84ff8083e39bc5428980b015e',
      defaultReferencesBefore: [{ path: 'compose.prod-local.yaml', service: 'minio' }] },
    { component: 'dozzle', sourceBeforeRef: 'amir20/dozzle@sha256:27128281cc1f93b0f849f2a5fb4ef9c12a0cce1135ab3b6fede27f9867c8a1c2',
      defaultReferencesBefore: [{ path: 'compose.yaml', service: 'log-viewer' },
        { path: 'compose.prod-local.yaml', service: 'dozzle' },
        { path: 'docker-compose.yaml', service: 'dozzle' }] },
  ];
}
const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');

// Public entry points accept these names, never a caller-supplied manifest path.
export function reviewedImageSet(name = 'baseline') {
  assert.ok(typeof name === 'string' && (name === 'baseline' || Object.hasOwn(RELEASE_SETS, name)), 'reviewed_image_set_unknown');
  return Object.freeze({ name, path: name === 'baseline' ? BASELINE_PATH : RELEASE_SETS[name].path });
}

export function reviewedImageSetForComponent(component, manifestPath) {
  // Historical records without an explicit path use the component's first registered manifest.
  const match = Object.entries(RELEASE_SETS).find(([, value]) => value.component === component && (manifestPath === undefined || value.path === manifestPath));
  assert.ok(match, 'activation_versioned_manifest_component');
  return reviewedImageSet(match[0]);
}

export function selectedReviewedImageSet(environment = process.env) {
  return reviewedImageSet(environment.OTZIV_REVIEWED_IMAGE_SET === undefined ? 'baseline' : environment.OTZIV_REVIEWED_IMAGE_SET);
}

export function validateReviewedImageSet(name, manifestBytes, baselineBytes = manifestBytes) {
  const selected = reviewedImageSet(name);
  assert.equal(sha256(baselineBytes), BASELINE_MANIFEST_SHA256, 'reviewed_image_set_baseline_changed');
  if (selected.name === 'baseline') {
    assert.equal(sha256(manifestBytes), BASELINE_MANIFEST_SHA256, 'reviewed_image_set_baseline_changed');
    return JSON.parse(manifestBytes);
  }
  const baseline = JSON.parse(baselineBytes), manifest = JSON.parse(manifestBytes);
  assert.equal(manifest.schema, baseline.schema, 'reviewed_image_set_schema');
  assert.equal(manifest.repository, baseline.repository, 'reviewed_image_set_repository');
  assert.equal(manifest.publicationSet, selected.name, 'reviewed_image_set_manifest_mismatch');
  assert.equal(manifest.baselineManifestSha256, BASELINE_MANIFEST_SHA256, 'reviewed_image_set_baseline_binding');
  assert.ok(Array.isArray(manifest.images) && manifest.images.length === 1, 'reviewed_image_set_single_component_required');
  const definition = RELEASE_SETS[name];
  const image = manifest.images[0], original = [...baseline.images, ...supplementalReviewedSources()].find(item => item.component === definition.component);
  assert.equal(image.component, definition.component, 'reviewed_image_set_component');
  assert.equal(image.context, definition.context, 'reviewed_image_set_context');
  assert.equal(image.dockerfile, definition.dockerfile, 'reviewed_image_set_dockerfile');
  assert.match(image.dockerfileSha256 || '', /^[a-f0-9]{64}$/, 'reviewed_image_set_dockerfile_hash');
  assert.equal(image.platform, 'linux/amd64', 'reviewed_image_set_platform');
  assert.equal(image.prepare, undefined, 'reviewed_image_set_preparation_forbidden');
  assert.equal(image.sourceBeforeRef, original.sourceBeforeRef, 'reviewed_image_set_historical_source_changed');
  assert.deepEqual(image.defaultReferencesBefore, original.defaultReferencesBefore, 'reviewed_image_set_service_coverage_changed');
  if (['c26-keycloak', 'c35-keycloak', 'c43-keycloak', 'c45-keycloak', 'c48-keycloak', 'c66-keycloak', 'c71-keycloak', 'c74-keycloak'].includes(name)
    || OVERLAYS.get(name)?.component === 'keycloak')
    assert.equal(image.knownRuntimeDependencyPolicy, C26_POLICY, 'reviewed_image_set_dependency_policy');
  if (name === 'c75-keycloak')
    assert.equal(image.knownRuntimeDependencyPolicy, C75_POLICY, 'reviewed_image_set_dependency_policy');
  return manifest;
}

export async function readReviewedImageSet(sourceRoot, name = 'baseline') {
  const selected = reviewedImageSet(name), root = await realpath(sourceRoot);
  async function fixedFile(path) {
    const actual = await realpath(resolve(root, path)), inside = relative(root, actual);
    assert.ok(inside && inside !== '..' && !inside.startsWith('..' + sep) && !isAbsolute(inside), 'reviewed_image_set_symlink_escaped');
    return readFile(actual);
  }
  const baselineBytes = await fixedFile(BASELINE_PATH);
  const bytes = selected.name === 'baseline' ? baselineBytes : await fixedFile(selected.path);
  return { ...selected, bytes, manifest: validateReviewedImageSet(selected.name, bytes, baselineBytes), sha256: sha256(bytes) };
}

export function publicationSetFields(name = 'baseline') {
  const selected = reviewedImageSet(name);
  // C7 receipts predate this optional discriminator and retain their exact shape.
  return selected.name === 'baseline' ? {} : { manifestSet: selected.name, manifestPath: selected.path };
}

export function assertPublicationSet(record, name = 'baseline') {
  const selected = reviewedImageSet(name);
  assert.equal(record.manifestSet === undefined ? 'baseline' : record.manifestSet, selected.name, 'anonymous_publication_manifest_set_mismatch');
  assert.equal(record.manifestPath === undefined ? BASELINE_PATH : record.manifestPath, selected.path, 'anonymous_publication_manifest_path_mismatch');
}
