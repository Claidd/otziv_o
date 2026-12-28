# MySQL C73 and PostgreSQL C72 runtime review, 2026-12-28

## MySQL

The C73 image updates the signed Oracle Linux shadow-utils and sqlite-libs packages.
The MySQL server remains at 9.7.3. Its binary digest and the remaining package
inventory must match C72. Build evidence comes from [run 52398260671](https://github.com/Claidd/otziv_o/actions/runs/52398260671).
The release requires the final digest rehearsal, including a same-volume rollback
and restore to a fresh volume. The rehearsal accepts a gzip stream from a sanitized
local restore with `--dump -`. It records only hashes, counts and check results.

Use the standard `deploy.ps1` workflow with `-ImageTransport Direct -CoordinatedMysqlRefresh`
for this transition. The cutover verifies the current C72 identity, the C73 digest,
the existing data volume and the encrypted backup before replacing the container.
It compares the data and schema while writers are stopped. PostgreSQL stays at C72.

## PostgreSQL

The additional reachability analysis applies to one config and the repository's
three reviewed Compose service definitions. It expires on 2027-01-28 UTC. It retains
the underlying publication receipt, raw counts, expiry and all earlier checks.
A new vendor fix, new version, different package, different config, changed
service definition or critical severity requires independent review.

* [CVE-2026-144715](https://security-tracker.debian.org/tracker/CVE-2026-144715)
  affects KDB in the KDC and kadmind. The inherited, verified filesystem has
  only the four client packages, with no KDC, kadmind or KDB implementation.
* [CVE-2026-144713](https://security-tracker.debian.org/tracker/CVE-2026-144713)
  requires rule-based auth_to_local mapping in a Kerberos realm. This image has
  no Kerberos configuration or keytab, and neither PostgreSQL nor libpq imports
  the affected local-name mapping entry points. The production check found
  only trust and scram-sha-256 methods, zero malformed HBA entries and no
  external Kerberos configuration. GSSAPI support alone does not establish
  the required mapping rules.
* [CVE-2026-146838](https://nvd.nist.gov/vuln/detail/CVE-2026-146838)
  requires the affected locale conversion path. The image contains charmap
  sources and conversion modules. The compiled archive, SHA-256
  `4c3b8c3ae5e03113701a5e760ca2135573679e212e048a578d04c1651cee43c0`,
  lists only en_US.utf8 under `localedef --list-archive`, both on the isolated
  image and on the server. The only separate locale is C.utf8. All four
  databases use en_US.utf8. Neither CP1255 nor CP1258 is a selectable locale.

Reassess before adding realm configuration, GSS user mappings, locale files,
environment overrides or additional mounts. The reviewed production container
mounts only the PostgreSQL data directory. This assessment applies to the
reviewed deployment configuration and does not cover other uses of the image.
