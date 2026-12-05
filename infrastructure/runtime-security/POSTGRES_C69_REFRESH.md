# C69: PostgreSQL 17.12, official OpenSSL update

This candidate changes only the three official Debian packages `libssl3t64`,
`openssl-provider-legacy` and `openssl`, from `3.5.7-1~deb13u3` to
`3.5.10-1~deb13u1` (trixie-security). The update fixes the two OpenSSL QUIC
findings CVE-2026-107494 and CVE-2026-124709 that the C64 review had covered
until Debian shipped a fix, and the other OpenSSL findings fixed in 3.5.10.
Exact archives, their authenticated Debian index metadata and their complete
file inventories are bound in `c69-postgres-os-packages.json`, pinned from the
signed trixie-security index after an authenticated `apt-get update` in the
immutable Debian trixie build tools of the recipe.

PostgreSQL, Kerberos, gosu, zstd, launch configuration and all unrelated files
must remain identical to accepted C64. PostgreSQL stays at 17.12; no schema
migration. `/etc/ssl/openssl.cnf` is byte-identical in both versions, so its
dpkg conffile record is kept; the recipe refuses the build if the parent file was
modified or the new conffile differs. Maintainer scripts keep their package mode.

The scan preserves all raw findings. Only the source-level decisions that C64
itself inherited from the byte-bound C58 receipt carry over, after revalidating
the published C64 runtime proof against its own C58 parent. The C64 OpenSSL QUIC
review is not inherited: any OpenSSL finding of the candidate, fixed or not,
remains blocking. The inherited decisions lapse with their source review on
1 January 2027 (`C69_REVIEW_UNTIL`). The PostgreSQL and libpq ELF imports are
captured without executing either program; their bytes must match C64.

- [Debian security tracker: openssl](https://security-tracker.debian.org/tracker/source-package/openssl)
- [OpenSSL 17 November: CVE-2026-124709](https://openssl-library.org/news/secadv/20261117.txt)
- [OpenSSL 24 November: CVE-2026-107494](https://openssl-library.org/news/secadv/20261124.txt)

Publication, anonymous download, exact image inspection, existing-user login,
database restore, same-volume update and both rollback paths are required before
activation. The rehearsal pairs the candidate with the active C66 Keycloak.
Local candidate fixtures under `fixtures/c69-postgres-candidate.*` exercise
rejection cases; they are not release acceptance evidence.

The production procedure is `coordinated_postgres_openssl_refresh.py`, selected
only for the exact C69 digest by `coordinated_postgres_cutover.py`. It requires
the release lock, paused self-heal, accepted C64 source and unchanged C66 issuer,
an additional encrypted database backup, the same data volume and exact table
fingerprints. Failure restores C64 on that volume before restarting the issuer.
Ordinary deployment cannot authorize a database image change. The release uses
`deploy.ps1 -ImageTransport Direct -CoordinatedPostgresRefresh` after exact-main CI.

## Activation

Published by Quality gates run 47455893034 (commit 145e28706, attempt 1) as
`ghcr.io/claidd/otziv-security@sha256:3a51c7d58720b58dd13c5c6a456d4a48eceb2141a823aaddf3f5f1cff9e7a002`
(config `sha256:45ff54807450e7d53da2f9e8b5b27b2adb0afde3bf813eeccb6472f9472e56f1`).
The publication scan passed with no OpenSSL finding; the anonymous download
matched the published digest. The stand rehearsal was replayed against that
digest with the active C66 Keycloak: all 102 tables, existing-user login, the
same-volume rollback to C64 and the fresh-restore rollback passed.
`proofs/c69-postgres/acceptance.json` binds the publication, download, rehearsal
and executed sources; CI now scans and exercises the activated C69 digest.

## Review renewal until 1 April 2027

The inherited C58-origin decisions lapsed on 1 January 2027 together with their
C16 source review. They were re-reviewed on 5 December 2026 and renewed until
1 April 2027, see [POSTGRES_REVIEW_RENEWAL_2026-12.md](POSTGRES_REVIEW_RENEWAL_2026-12.md).
Before that date a further renewal or a new reviewed PostgreSQL generation must be
active; otherwise the upstream image gate blocks every release again. Main CI of the C69 activation once
failed only on a transient registry pull of the unchanged observer fixture: such
a failure needs a fresh commit on main, never a rerun of the same Quality gates run.
