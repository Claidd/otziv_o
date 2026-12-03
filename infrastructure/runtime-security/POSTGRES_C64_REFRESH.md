# C64: PostgreSQL 17.12, official zstd update

This candidate changes only the two official Debian packages `libzstd1` and
`zstd`, from `1.5.7+dfsg-1` to `1.5.7+dfsg-1+deb13u1`. DSA-6657-1 addresses
CVE-2026-124851. Exact archives, their authenticated Debian index metadata and
their complete file inventories are bound in `c64-postgres-os-packages.json`.
PostgreSQL, Kerberos, gosu, launch configuration and all unrelated files must
remain identical to accepted C58. PostgreSQL stays at 17.12; no schema migration.

The scan preserves all raw findings. Existing source-level decisions are
inherited only after revalidating the byte-bound C58 receipt and unchanged files.
The two new OpenSSL advisories below describe QUIC resource exhaustion, not
PostgreSQL's TCP/TLS transport. The PostgreSQL and libpq ELF imports are captured
without executing either program: both use `TLS_method` and `SSL_CTX_new`, with
no QUIC import. Their bytes, the postgres command, entry point, complete image
configuration and TCP-only exposed port must match the accepted server.
Changing any of these rejects this service-specific applicability review.
It does not declare OpenSSL generally patched, nor authorize another entry point,
an OpenSSL QUIC server or untrusted native extensions.

- [Debian DSA-6657-1](https://lists.debian.org/debian-security-announce/2026/msg00579.html)
- [PostgreSQL 17 protocol: TCP and Unix sockets](https://www.postgresql.org/docs/17/protocol.html)
- [OpenSSL 17 November: CVE-2026-124709](https://openssl-library.org/news/secadv/20261117.txt)
- [OpenSSL 24 November: CVE-2026-107494](https://openssl-library.org/news/secadv/20261124.txt)

The additional OpenSSL review expires on 2 December 2026, after the vendor's
announced 1 December release. It covers only those two CVEs, those three exact
Debian package versions, and findings without a vendor fix. Any other finding,
including an unknown unfixed HIGH/CRITICAL, remains blocking. No scanner finding
is removed or its severity changed. The official zstd update must clear its
findings in the scanner itself.

Extension of 3 December 2026 (owner's decision): Debian did not ship the fix and
marked both CVEs for trixie as postponed ("Fix along with future update";
trixie and trixie-security remain vulnerable). The same review therefore holds
through 31 January 2027 (until 2027-02-01T00:00:00Z, `QUIC_REVIEW_EXTENDED_UNTIL`
in `postgres-c64-quic-extension.mjs`). `postgres-c64-adjudication.mjs` is an
executed source bound by `proofs/c64-postgres/acceptance.json` and stays byte for
byte unchanged; the extension module repeats its receipt and summary functions
verbatim except for the deadline, and the scanner, the verdict and the C64
activation check use it. The published C64 receipt keeps its original
`validUntil` of 2 December 2026 byte for byte. A Debian fix ends the
review earlier: a QUIC finding with a fixed version is never matched, so the
scan fails until a refreshed image with the fixed packages is activated.

Publication, anonymous download, exact image inspection, existing-user login,
database restore, same-volume update and both rollback paths are required before
activation. Local candidate fixtures under `fixtures/c64-postgres-candidate.*`
exercise rejection cases; they are not release acceptance evidence.

The production procedure is `coordinated_postgres_zstd_refresh.py`, selected only
for the exact C64 digest by `coordinated_postgres_cutover.py`. It requires the
release lock, paused self-heal, accepted C58 source and unchanged C48 issuer,
an additional encrypted database backup, the same data volume and exact table
fingerprints. Failure restores C58 on that volume before restarting the issuer.
Ordinary deployment cannot authorize a database image change. The release uses
`deploy.ps1 -ImageTransport Direct -CoordinatedPostgresRefresh` after exact-main CI.
