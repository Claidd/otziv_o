import { stat, readFile } from 'node:fs/promises';
import { isAbsolute } from 'node:path';
import { httpsEndpoint } from './storage.mjs';

export function required(value, code) {
  if (typeof value !== 'string' || !value.trim() || /REQUIRED|CHOOSE|CHANGE_ME|\.invalid/i.test(value)) {
    throw new Error(code);
  }
  return value;
}
export function positive(value, code, maximum = Number.MAX_SAFE_INTEGER) {
  if (!Number.isSafeInteger(value) || value < 1 || value > maximum) throw new Error(code);
}
// Keep the recovery runtime paired with the published PostgreSQL activation.
// Other images in the shared GHCR repository are not PostgreSQL runtimes.
export const REVIEWED_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:7389cb21c2e0ebd6b92850c1897401962838904641bd6f16ccf1bd565820a1c7';
// Retain the C71 runtime for backups taken before the gosu rebuild.
export const PRE_GOSU_1275_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:c1529c5114b4cee03950f92b764b1be7d938eac4cc3db23b6ac9cee08eda42fb';
// Backups taken before the C71 glibc refresh still require their original image.
export const PRE_GLIBC_REFRESH_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:3a51c7d58720b58dd13c5c6a456d4a48eceb2141a823aaddf3f5f1cff9e7a002';
// Existing paired backups retain the exact accepted C64 runtime for rollback.
export const PRE_OPENSSL_REFRESH_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:424d740556e05b53387471e87ce10c8e11399bef1b2f97aad294dd9c955a9052';
// Existing paired backups retain the exact accepted C58 runtime for rollback.
export const PRE_ZSTD_REFRESH_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:b3eb812fca1c3e2d09a033f0059a5b8b66bf3d6567c5ad09d12c4e4d7bd4a21c';
// Existing C54 backups retain their original runtime for exact recovery.
export const PRE_GOSU_REFRESH_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:32adf590dacac8d07c6dcd5bfbad27d527ae2ddf18e9822a404ba52ce69524a2';
export const PRE_17_12_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:13d2e1ba01b593f1f284d5d7869a9994f5251f036355e90064406ca4e7d809fc';
// Backups made before the coordinated C51 zlib refresh still require their C36 runtime.
export const PRE_ZLIB_REFRESH_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:26663e414ba75586834873d6a43d8c1a105c12f58804e7fb961581d61a6dbdd5';
// Backups made before the coordinated C36 refresh still require their original C23 runtime.
export const PRE_SSL_REFRESH_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:c974c12a1107e314b1ba8cf65bd1fc5b6964645ced420c2151d336ee8a9a6534';
// Preserve the exact pre-OpenSSL image for retained backup restore and rollback.
export const SSL_REFRESH_PARENT_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:a30a580feb45fce65b87d21a104d407d3d1c5b255ae0e9a05ce9903e10adb270';
// Existing encrypted backups keep their original runtime identity for rollback.
export const PREVIOUS_REVIEWED_POSTGRES_IMAGE = 'ghcr.io/claidd/otziv-security@sha256:07834abbfd80ed7183afa9096db99afc4d93b99fd51aae726e550d07ade65dbf';
export function assertPostgresImage(value) {
  if (typeof value !== 'string' || (!/^postgres(?::[A-Za-z0-9_][A-Za-z0-9_.-]{0,127})?@sha256:[a-f0-9]{64}$/.test(value) &&
      value !== REVIEWED_POSTGRES_IMAGE && value !== PRE_GOSU_1275_POSTGRES_IMAGE && value !== PRE_GLIBC_REFRESH_POSTGRES_IMAGE && value !== PRE_OPENSSL_REFRESH_POSTGRES_IMAGE && value !== PRE_ZSTD_REFRESH_POSTGRES_IMAGE && value !== PRE_GOSU_REFRESH_POSTGRES_IMAGE && value !== PRE_17_12_POSTGRES_IMAGE && value !== PRE_ZLIB_REFRESH_POSTGRES_IMAGE && value !== PRE_SSL_REFRESH_POSTGRES_IMAGE &&
      value !== PREVIOUS_REVIEWED_POSTGRES_IMAGE && value !== SSL_REFRESH_PARENT_POSTGRES_IMAGE)) throw new Error('postgres_image_not_pinned');
}
export function validateConfig(config) {
  if (config.schema !== 'otziv-recovery-config-v1') throw new Error('config_schema_invalid');
  for (const key of ['owner', 'keyId', 'releaseCommit', 'keycloakVersion', 'postgresImage']) required(config[key], `${key}_missing`);
  required(config.primaryStorageBucket, 'primary_storage_bucket_identity_missing');
  if (!/^[a-f0-9]{40}$/.test(config.releaseCommit)) throw new Error('release_commit_invalid');
  assertPostgresImage(config.postgresImage);
  if (!isAbsolute(config.workDirectory || '')) throw new Error('work_directory_not_absolute');
  positive(config.rpoSeconds, 'rpo_missing');
  positive(config.rtoSeconds, 'rto_missing');
  positive(config.maxDumpBytes, 'dump_limit_missing', 4 * 1024 ** 3 - 36);
  positive(config.dumpTimeoutSeconds, 'dump_timeout_missing', 86_400);
  const pg = config.postgres || {};
  for (const key of ['host', 'user', 'database']) required(pg[key], `postgres_${key}_missing`);
  positive(pg.port, 'postgres_port_invalid', 65535);
  positive(pg.major, 'postgres_major_missing', 99);
  if (pg.transport !== 'unix' && pg.transport !== 'tls-verify-full') throw new Error('postgres_transport_unverified');
  if (pg.transport === 'unix' && (!pg.host.startsWith('/') || !isAbsolute(pg.host))) throw new Error('postgres_socket_invalid');
  if (pg.transport === 'tls-verify-full') required(pg.sslRootCert, 'postgres_ca_missing');
  const storage = config.storage || {};
  for (const key of ['endpoint', 'bucket', 'region', 'prefix']) required(storage[key], `storage_${key}_missing`);
  httpsEndpoint(storage.endpoint);
  if (storage.independentConfirmed !== true || storage.privateConfirmed !== true || storage.versioningConfirmed !== true) {
    throw new Error('storage_independence_privacy_versioning_unconfirmed');
  }
  if (typeof storage.requireServerSideEncryption !== 'boolean') throw new Error('storage_sse_choice_missing');
  if (storage.retention?.enabled) {
    positive(storage.retention.days, 'retention_invalid', 36500);
    if (!['GOVERNANCE', 'COMPLIANCE'].includes(storage.retention.mode)) throw new Error('retention_mode_invalid');
  }
  if (storage.bucket === config.primaryStorageBucket) throw new Error('primary_storage_bucket_reused');
  return config;
}

export async function readConfig(path) { return validateConfig(JSON.parse(await readFile(path, 'utf8'))); }

export async function protectedFile(path) {
  if (!path || !isAbsolute(path)) throw new Error('protected_file_missing');
  const info = await stat(path);
  if (!info.isFile() || (process.platform !== 'win32' && (info.mode & 0o077))) throw new Error('protected_file_permissions_invalid');
}
