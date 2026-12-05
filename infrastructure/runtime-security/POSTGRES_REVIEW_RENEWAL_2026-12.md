# PostgreSQL and JTidy review renewal, December 2026

Two reviews of September 2026 would have expired on **1 January 2027**. After that date
every release would have been blocked:

- **PostgreSQL reviews.** These are the C14 root review, C15 (libxml2 Python bindings),
  C16 (PCRE2), the September libxml2 supplement and the C58 receipt whose decisions C69
  inherits. Every PostgreSQL and Keycloak activation replays them. With the clock moved
  to 2 January 2027, the following failed on `postgres_review_expired`:
  - the activation check (`reviewed-image-defaults.mjs`, CI and `deploy.ps1`);
  - the issuer CI fixture;
  - the C69 scans;
  - 95 of 1,417 infrastructure tests.
- **JTidy suppression.** The rule in `maven-false-positives.xml` for
  `com.github.jtidy:jtidy:1.0.5` / CVE-2023-34623 would have stopped applying, so the
  required «Dependency audit» check would have failed.

Both were reviewed again on 5 December 2026 and renewed until **1 April 2027**.

## PostgreSQL: what was reviewed again

The active image is C69, `ghcr.io/claidd/otziv-security@sha256:3a51c7d5…e7a002`. It
subtracts exactly 14 inherited decisions. Each one was checked against the Debian security
tracker on 5 December 2026 and against the published C69 runtime inventory. Snapshots of
the tracker pages are stored in
`adjudications/postgres-review-renewal-2026-12/debian-tracker/` and are bound by hash.

| Package and version | CVE | Debian trixie | Fact in the C69 runtime |
| --- | --- | --- | --- |
| libsystemd0 257.13-1~deb13u1 | CVE-2026-16742 | no-dsa; fixed upstream in 258.10/261.2 | The bug is in systemd-homed. No homed, homework or homectl is present; only `libsystemd.so.0.40.0`. |
| libtinfo6, ncurses-base 6.5+20250216-2 | CVE-2025-69720 | no-dsa | The bug is in the `infocmp` CLI (`analyze_string`). infocmp, tic, toe, captoinfo and infotocap are absent. |
| libuuid1 2.41.5-0+deb13u1 | CVE-2026-76642, -78408, -78409, -78410 | no-dsa | The bugs are in mount, nsenter, X-mount.subdir and restricted bind mounts. mount, umount, nsenter, mount helpers and libmount are absent; only `libuuid.so.1.3.0`. |
| libxml2-16 2.15.4 | CVE-2026-6653, -86138, -86140, -86142, -86143, -86144 | no-dsa | Fixed in upstream 2.11.0 or 2.15.4. The runtime has only the upstream 2.15.4 build `usr/local/lib/libxml2.so.16.1.4` and no Debian libxml2. |
| libxml2-16 2.15.4 | CVE-2026-74860 | no-dsa | The bug is in the Python bindings. The runtime contains no Python and no libxml2mod. |

No advisory widened its scope and no Debian fix appeared. If Debian ships a fix, the
scanner reports a fixed version and the decision no longer matches, so the finding blocks
again. A fresh scan of the C69 digest with the vulnerability database of 5 December 2026
found exactly these 14 subtracted findings and no other HIGH or CRITICAL finding.

## PostgreSQL: how the renewal works

Published acceptances bind the reviews, receipts and executed modules of C14, C15, C16,
the September libxml2 supplement, C58, C64 and C69 byte for byte. Editing any of them
would invalidate every acceptance. They therefore stay unchanged. Their expiry checks read
the wall clock (`now = new Date()`).

`postgres-review-renewal.mjs` handles the new deadline:

1. **Binds the renewal.** It pins `renewal.json` by SHA-256. The document names:
   - every renewed source, by path, hash and original dates;
   - the 14 decisions;
   - the affected implementations, which must be absent, and the inventoried libraries,
     which must be present;
   - the tracker evidence.

   The module refuses the renewal unless all of these hold:
   - every original review was still in force at `reviewedAt` (2026-12-05T11:15:00Z);
   - the hashes are unchanged;
   - the C69 receipt carries exactly these decisions.
2. **Replaces the clock in a narrow scope.** `withPostgresReviewRenewal(fn)` runs `fn` in
   an `AsyncLocalStorage` scope where only the listed review modules read `reviewedAt`:
   - the C14, C15, C16 and C17 adjudication modules;
   - the September libxml2 review;
   - the C69 adjudication;
   - the C64 QUIC extension.

   Every other clock reader, and every reader outside the scope, keeps the real time. The
   unchanged derivations therefore replay exactly as of the renewal.
3. **Applies the deadline to the real clock.** The scope opens only for real times in
   `[reviewedAt, validUntil)`. From 1 April 2027 it refuses
   (`postgres_review_renewal_expired`), and every check fails again without any change.
4. **Fails closed on scans.** A scan of the C69 image subtracts a finding only if it is one
   of the 14 renewed decisions, unchanged and still without a fixed version. The runtime
   must still lack every affected implementation and still contain every inventoried
   library.

The renewal applies in these places:

| Place | What runs under the renewal |
| --- | --- |
| `reviewed-image-defaults.mjs` | `validateReviewedDefaults` and `validateActivation`: the activation check, the issuer CI fixture and the Keycloak lineage replays. |
| `postgres-c69-activation.mjs` | The C69 receipt, the C64 lineage replay, and a check that the renewal names the active entry. |
| `scan.mjs` | The C69 adjudication: pinned upstream scan, PostgreSQL CI fixture and the scan of `production_images.py`. |
| `scan-verdict.mjs` | The C69 verdict. |
| Historical tests (23 files) | `enterPostgresReviewRenewal()` after the imports. |

**QUIC review.** The owner's QUIC decision of 3 December 2026 ends on 1 February 2027.
It concerns OpenSSL 3.5.7 of the replaced C64 image. C69 replaced those packages byte for
byte and inherits no OpenSSL decision. Inside the C69 lineage replay the QUIC check is
therefore read as of `reviewedAt`, as provenance only. Outside it, for example for any scan
of a C64 image, the QUIC decision still ends on 1 February 2027.

## JTidy

As of 5 December 2026:

- Maven Central still lists 1.0.5 as the latest `com.github.jtidy` release (metadata
  updated 2023-09-17).
- NVD still limits CVE-2023-34623 to `versionEndIncluding r938` (modified 2026-06-17).
- All three build-support POMs still pin 1.0.5.

The match on 1.0.5 is therefore still the r938-versus-release comparison that the
maintainer identified. The September review proved the HTML nesting bound of exactly this
JAR in source and bytecode.

The renewal changes only the rule's `until` (2027-01-01Z → 2027-04-01Z) and one notes
sentence. The evidence and `renewal.json` are in `proofs/jtidy-renewal-2026-12/`.
`jtidy-adjudication.test.mjs` checks that the renewed rule turns back into the reviewed
rule from the frozen `after.xml` when the expiry and that sentence are undone. It also
checks that the renewal runs for at most 120 days.

## Verification

The clock was moved with a preload; the repository files were not changed for this.
Expected results:

| Clock | Activation check | Infrastructure tests |
| --- | --- | --- |
| 5 December 2026 | PASS | all pass |
| 2 January 2027 | PASS | all pass |
| 2 February 2027 | PASS | all pass |
| 2 April 2027 | FAIL `postgres_review_renewal_expired` | historical files fail as intended |

The original expiry checks were instrumented in memory. At every date inside the window
they report «open» with the same number of calls as today. They are replayed, not skipped.
`postgres-review-renewal.test.mjs` runs a child process with a shifted clock and confirms
that:

- inside the scope only the listed modules see the renewal instant;
- outside the scope C14 and C69 expire;
- from 1 April 2027 the scope refuses.

## Before 1 April 2027

Do one of the following:

- Review the decisions again and add a new renewal document under its own directory, with
  its own pinned hash.
- Activate a new reviewed PostgreSQL generation that no longer inherits them.

The same applies to JTidy, unless the dependency changes. These owner decisions are not
covered here and end earlier:

- npm `tar` and OpenTelemetry in Tempo and Alloy: 31 January 2027;
- Grafana OpenFGA: 31 January 2027;
- the C64 QUIC decision outside the C69 lineage: 1 February 2027.
