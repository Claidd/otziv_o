import {validateC72Acceptance,validateC72Transition,coupleC72} from './postgres-c72-activation.mjs';
import {selectPostgresC72Fixture} from './ci-postgres-c72-fixture.mjs';
import { isCompactC78, validateCompactMonitoring, validateAlloyC77Inventory } from './c76-monitoring-activation.mjs';
import {buildTriage} from './triage-report.mjs';
import {coupleC75, validateC75Issuer} from './keycloak-c75-activation.mjs';
import {coupleC74, validateC74Issuer} from './keycloak-c74-activation.mjs';
import {validateC71Acceptance,validateC71Transition,validateC71Issuer,coupleC71} from './postgres-c71-activation.mjs';
import {selectPostgresC71Fixture} from './ci-postgres-c71-fixture.mjs';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { lstat, open, readFile, readdir, realpath } from 'node:fs/promises';
import { basename, dirname, isAbsolute, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gunzipSync } from 'node:zlib';
import { inventory, repositoryInventory } from './upstream-images.mjs';
import { validateManifest } from './publish-reviewed-images.mjs';
import { assertPulledImage, validatePublication } from './verify-anonymous-download.mjs';
import { checkedJson, SOURCE_REPOSITORY, verifyRegistryEvidence } from './registry-evidence.mjs';
import { checkKeycloakRuntimeDependencies, requiresKeycloakDependencyProof } from './keycloak-runtime-dependencies.mjs';
import { loadReviewedProof, matchingFindings } from './grafana-tempo-adjudication.mjs';
import { summarizeReport, TRIVY_IMAGE } from './scan.mjs';
import { combinedScanSummary } from './scan-verdict.mjs';
import { C43_ALLOY_PROOF_LABEL, C43_ALLOY_BUILD_INFO_READER, C55_ALLOY_BUILD_INFO_READER, C72_ALLOY_BUILD_INFO_READER } from './alloy-c43-adjudication.mjs';
import {validateGuavaC43Activation,couplePostgresC36WithKeycloakC43} from './guava-c43-activation.mjs';
import {validateBrotliC45Activation,couplePostgresC36WithKeycloakC45} from './brotli-c45-activation.mjs';
import {validateAptC48Activation,couplePostgresC36WithKeycloakC48} from './apt-c48-activation.mjs';
import {overlayForSet, overlayForManifest, overlayCompressedProofs} from './os-package-overlay-registry.mjs';
import {validateOverlayActivation, coupleOverlayKeycloak} from './os-package-overlay.mjs';
import {validateC65ActivationScan} from './c65-refresh.mjs';
import {validateC68ActivationScan} from './c68-refresh.mjs';
import {validateC64Acceptance,validateC64Transition} from './postgres-c64-activation.mjs';
import {coupleC64WithC66, validateC66Acceptance, manifest as passkeyManifest} from './passkeys-c66-activation.mjs';
import {selectPostgresC64Fixture} from './ci-postgres-c64-fixture.mjs';
import {validateC69Acceptance,validateC69Transition,coupleC69WithC66} from './postgres-c69-activation.mjs';
import {selectPostgresC69Fixture} from './ci-postgres-c69-fixture.mjs';
import {withPostgresReviewRenewal} from './postgres-review-renewal.mjs';
import {validateC61ActivationScan} from './c61-refresh.mjs';
import {validateC59ActivationScan} from './c59-refresh.mjs';
import {validateC55ActivationScan} from './c55-refresh.mjs';
import {validateC50ActivationScan} from './c50-refresh.mjs';
import { assertPublicationSet, reviewedImageSetForComponent, supplementalReviewedSources, validateReviewedImageSet } from './reviewed-image-sets.mjs';
import { validateDatabaseTransitionReadiness } from './mysql-c73-readiness.mjs';
import { validatePostgresActivationScan, validatePostgresTransitionReadiness } from './postgres-c16-activation.mjs';
import { validatePublishedKeycloakMigrationAcceptance,
  assertPostgresKeycloakCoupling } from './postgres-transition-readiness.mjs';
import {validateKeycloakC19Acceptance} from './keycloak-c19-acceptance.mjs';
import {validateKeycloakC22Acceptance,coupleKeycloakC22} from './keycloak-c22-acceptance.mjs';
import {validateSslRefreshActivation,validateSslRefreshTransition,coupleSslRefresh} from './ssl-refresh-activation.mjs';
import {validateJacksonRefreshActivation} from './jackson-refresh-activation.mjs';
import {validateJacksonCoreRefreshActivation} from './jackson-core-refresh-activation.mjs';
import {validateVertxC35Activation,coupleVertxC35} from './vertx-c35-activation.mjs';
import {validatePostgresC36Acceptance,validatePostgresC36Transition,
  couplePostgresC36WithKeycloakC35} from './postgres-c36-activation.mjs';
import {validatePostgresC51Acceptance,validatePostgresC51Transition,
  couplePostgresC51WithKeycloakC48} from './postgres-c51-activation.mjs';
import {validateC54Acceptance,validateC54Transition} from './postgres-c54-activation.mjs';
import {validateC58Acceptance,validateC58Transition} from './postgres-c58-activation.mjs';
import { validateC70NodeInventory } from './c70-node.mjs';

const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');
const DATABASE_HOLD = new Set(['mysql', 'postgres']);
// Superseded monitoring generations no longer have activation scan validators.
// Refuse them instead of trusting their publication summary alone.
const SUPERSEDED_MONITORING_SETS = new Set(['c29-alloy', 'c36-alloy', 'c29-grafana', 'c30-grafana',
  'c36-grafana', 'c40-grafana', 'c41-grafana']);
const MANIFEST = 'infrastructure/runtime-security/reviewed-images.json';
// The C7 publication binds these exact bytes, including the original service/path coverage.
const MANIFEST_SHA256 = 'd48bdb7d6d869cde5d6f1a7b089491765e3eeaf46e0b0b6bb51b7719b38d3ef2';
const ACTIVATIONS = 'infrastructure/runtime-security/reviewed-image-activations.json';
const EVIDENCE_FILE = /^registry-(?:index|amd64-(?:manifest|config)|attestation-[0-9]+(?:-payload-[0-9]+)?)\.json$/;
// These unmodified public scanner/OCI payloads contain high-entropy hashes
// that resemble credentials. Retain their exact bytes compressed and verify them
// before any publication or registry checks consume them.
const COMPRESSED_PROOFS = new Map([
  ['infrastructure/runtime-security/proofs/c78-prometheus/anonymous/registry-attestation-0-payload-0.json', '453dd239d50343ed83f49a49d539f7df95480f41f98ffb96e570af92f6c97a82'],
  ['infrastructure/runtime-security/proofs/c78-prometheus/publication/registry-attestation-0-payload-0.json', '453dd239d50343ed83f49a49d539f7df95480f41f98ffb96e570af92f6c97a82'],
  ['infrastructure/runtime-security/proofs/c78-prometheus/publication/vulnerabilities.json', 'a11459ec316a74e987971541a2d640888b2b82833634d05acf53649db7c0e7da'],
  ['infrastructure/runtime-security/proofs/c78-prometheus/publication/vulnerabilities.sbom.cdx.json', 'f9745b324cbdfba3e6d73dcdf2fcd6e4b1f43257d1c2cf632215402a96abcfe1'],
  ['infrastructure/runtime-security/proofs/c78-loki/anonymous/registry-attestation-0-payload-0.json', '6b66e4aa68606150fac10744f36c49cb3d60329d0f14daf8d68b2538d9d9b3e2'],
  ['infrastructure/runtime-security/proofs/c78-loki/publication/registry-attestation-0-payload-0.json', '6b66e4aa68606150fac10744f36c49cb3d60329d0f14daf8d68b2538d9d9b3e2'],
  ['infrastructure/runtime-security/proofs/c78-loki/publication/vulnerabilities.json', '632e9809830a453cd474f332ed88db1d5bea3511c851294fd5caea2ffab09382'],
  ['infrastructure/runtime-security/proofs/c78-loki/publication/vulnerabilities.sbom.cdx.json', '4170b2d2127b30b0f0e9f145c449335849d2e1a8a790e175fb00e06fadeea2e8'],
  ['infrastructure/runtime-security/proofs/c78-tempo/anonymous/registry-attestation-0-payload-0.json', '05366d89b745c26ca1bb1e23820ca887a4fd8b9e665b7fd3c8a3f8edc14e21cd'],
  ['infrastructure/runtime-security/proofs/c78-tempo/publication/registry-attestation-0-payload-0.json', '05366d89b745c26ca1bb1e23820ca887a4fd8b9e665b7fd3c8a3f8edc14e21cd'],
  ['infrastructure/runtime-security/proofs/c78-tempo/publication/vulnerabilities.json', '366d2625fca41b0dbd79b3c86a37129b2cf85071589eb712adaf7ba0e56e9aa6'],
  ['infrastructure/runtime-security/proofs/c78-tempo/publication/vulnerabilities.sbom.cdx.json', '20daadce0427656f1b82b0343ae7a9fa87fa246f0677bd7c777c36b24848a5db'],
  ['infrastructure/runtime-security/proofs/c77-alloy/anonymous/registry-attestation-0-payload-0.json', '279d4385bbff9b608d56ea582564821df3230a640f70d704be8498b41efc3178'],
  ['infrastructure/runtime-security/proofs/c77-alloy/publication/registry-attestation-0-payload-0.json', '279d4385bbff9b608d56ea582564821df3230a640f70d704be8498b41efc3178'],
  ['infrastructure/runtime-security/proofs/c77-alloy/publication/vulnerabilities.json', 'b017606bb11c2e8005efc7ddb576ba7f252377ad4f0c8cbb15ba4b3d6095c771'],
  ['infrastructure/runtime-security/proofs/c77-alloy/publication/vulnerabilities.sbom.cdx.json', '9e9d23bdf302b26c23df16a8e1106fc0ef8caa1b6de1c5a06654c9b2af9214d1'],
  ['infrastructure/runtime-security/proofs/c76-grafana/anonymous/registry-attestation-0-payload-0.json', 'ba6d71faff11174d41546eb7b8fc01f2ced72b0950a2dd00b46999db1c21c4c4'],
  ['infrastructure/runtime-security/proofs/c76-grafana/publication/registry-attestation-0-payload-0.json', 'ba6d71faff11174d41546eb7b8fc01f2ced72b0950a2dd00b46999db1c21c4c4'],
  ['infrastructure/runtime-security/proofs/c76-grafana/publication/vulnerabilities.json', 'ac545b3c68795e7f6fc554b0d0970584e4a88390576c2ff6ebedcf9c05bc60c9'],
  ['infrastructure/runtime-security/proofs/c76-grafana/publication/vulnerabilities.sbom.cdx.json', '53b7f2c7ae0a194418c991d774b9106a8472f3724caad3af7835a7fb541ad638'],
  ['infrastructure/runtime-security/proofs/c75-certbot/anonymous/registry-attestation-0-payload-0.json', '92a7a31fe79e2705a6a62ee9d6a7802d23923960bc1201134a5a2beb02b8ac56'],
  ['infrastructure/runtime-security/proofs/c75-certbot/publication/registry-attestation-0-payload-0.json', '92a7a31fe79e2705a6a62ee9d6a7802d23923960bc1201134a5a2beb02b8ac56'],
  ['infrastructure/runtime-security/proofs/c75-certbot/publication/vulnerabilities.sbom.cdx.json', '969f5c5962497d96d40fdedde1f4d08811d006929551cb79cb172a2204b5c1a0'],
  ['infrastructure/runtime-security/proofs/c75-certbot/publication/vulnerabilities.json', 'b81c6df85527714a2f3930a29dc82861094c162361ff456930a14fac8e0a6dfa'],
  ['infrastructure/runtime-security/proofs/c75-keycloak/anonymous/registry-attestation-0-payload-0.json', '1bca280706d3b88ffc14b5541cb75cd89abf90d24e0ad4803349f65d79607b44'],
  ['infrastructure/runtime-security/proofs/c75-keycloak/publication/registry-attestation-0-payload-0.json', '1bca280706d3b88ffc14b5541cb75cd89abf90d24e0ad4803349f65d79607b44'],
  ['infrastructure/runtime-security/proofs/c75-keycloak/publication/vulnerabilities.sbom.cdx.json', '08a74b7309425782ee7ff84ac5837907b93f0862ca7944e60725bd354e1eb80e'],
  ['infrastructure/runtime-security/proofs/c75-keycloak/publication/vulnerabilities.json', '59f36f7276767d5cd3de807a07dae2422ffbc4fbb9eedac70513fa572c8f6ea3'],
  ['infrastructure/runtime-security/proofs/c75-phpmyadmin/anonymous/registry-attestation-0-payload-0.json', 'a47014b63f7da41310348e8051a51fb1d36954bb4f29f91976caf2995defc7f8'],
  ['infrastructure/runtime-security/proofs/c75-phpmyadmin/publication/registry-attestation-0-payload-0.json', 'a47014b63f7da41310348e8051a51fb1d36954bb4f29f91976caf2995defc7f8'],
  ['infrastructure/runtime-security/proofs/c75-phpmyadmin/publication/vulnerabilities.sbom.cdx.json', '8a025696b00a66e512deae909d3faa66141d2b8cc1c16d6ee9f5f0d8c39ccbf1'],
  ['infrastructure/runtime-security/proofs/c75-phpmyadmin/publication/vulnerabilities.json', 'd50b28258d9ec851b7edadfc510bbdbc4e7044bcb815ffc8ca62c85d423e1c4a'],
  ['infrastructure/runtime-security/proofs/c72-grafana/publication/registry-attestation-0-payload-0.json', '0cdba958d0d205cefe7c9574278784e8fbb2beed655f94cede22cd797034fd27'],
  ['infrastructure/runtime-security/proofs/c72-grafana/anonymous/registry-attestation-0-payload-0.json', '0cdba958d0d205cefe7c9574278784e8fbb2beed655f94cede22cd797034fd27'],
  ['infrastructure/runtime-security/proofs/c72-grafana/publication/vulnerabilities.sbom.cdx.json', 'bf2e61c1826fc5ef5abfa075261e9e6e16b9555a07291075e8df6dbd399fb54d'],
  ['infrastructure/runtime-security/proofs/c72-grafana/publication/vulnerabilities.json', '09772d93d50d23fdc5cc2a4fc2ef8ca886ea0effc0a8baf7ef9c22deef84cec1'],
  ['infrastructure/runtime-security/proofs/c72-alloy/publication/registry-attestation-0-payload-0.json', 'd7aef7c471a00b756f9bbe77688f1c2dd58cdb99d3ede9b07a7512797f6f87de'],
  ['infrastructure/runtime-security/proofs/c72-alloy/anonymous/registry-attestation-0-payload-0.json', 'd7aef7c471a00b756f9bbe77688f1c2dd58cdb99d3ede9b07a7512797f6f87de'],
  ['infrastructure/runtime-security/proofs/c72-alloy/publication/vulnerabilities.sbom.cdx.json', 'b924ede449b79f1e96811fb29cd4c3ca204ba321b90378619825c66da3de1793'],
  ['infrastructure/runtime-security/proofs/c72-alloy/publication/vulnerabilities.json', '4424b49e6c65c5e72ef355fc083a60c4fc281e8fd522a26cd8b6512b326d663f'],
  ['infrastructure/runtime-security/proofs/c71-alloy/publication/registry-attestation-0-payload-0.json', 'a236825f0043db6b627effb1e049d6ed26452694c093fa78b372d0154d29843b'],
  ['infrastructure/runtime-security/proofs/c71-alloy/anonymous/registry-attestation-0-payload-0.json', 'a236825f0043db6b627effb1e049d6ed26452694c093fa78b372d0154d29843b'],
  ['infrastructure/runtime-security/proofs/c71-alloy/publication/vulnerabilities.sbom.cdx.json', '420226d61bda355e24a2934c916e2a99fc399885e01340f3e9225816b607a1bc'],
  ['infrastructure/runtime-security/proofs/c71-alloy/publication/vulnerabilities.json', '8001fe87359d36f8c8cc65c04bd71489c386c995bf65f582d8aa70fcbfdbd958'],
  ['infrastructure/runtime-security/proofs/c71-tempo/publication/registry-attestation-0-payload-0.json', '78aefe43e2048e896bbceeadc71f14d1e7a84a6cbe6b194e44db85306fd00685'],
  ['infrastructure/runtime-security/proofs/c71-tempo/anonymous/registry-attestation-0-payload-0.json', '78aefe43e2048e896bbceeadc71f14d1e7a84a6cbe6b194e44db85306fd00685'],
  ['infrastructure/runtime-security/proofs/c71-tempo/publication/vulnerabilities.sbom.cdx.json', 'ab5826f312fb897f2687ed6f70eab287ddf2aea634183c414eb4d14227e26790'],
  ['infrastructure/runtime-security/proofs/c71-tempo/publication/vulnerabilities.json', '07952e4e2b905c176967a456228c10edbfecd70b88afc2c26435509f89b7d72f'],
  ['infrastructure/runtime-security/proofs/c71-grafana/publication/registry-attestation-0-payload-0.json', '5e219b88a390daaa2ff4b73d0a0b4e1573fbc966186bc46127b8748f3ad3ebc1'],
  ['infrastructure/runtime-security/proofs/c71-grafana/anonymous/registry-attestation-0-payload-0.json', '5e219b88a390daaa2ff4b73d0a0b4e1573fbc966186bc46127b8748f3ad3ebc1'],
  ['infrastructure/runtime-security/proofs/c71-grafana/publication/vulnerabilities.sbom.cdx.json', 'adf74468dccf7886e56b79c14e2fde60002cdb9c1eceaa4d8836404157b47537'],
  ['infrastructure/runtime-security/proofs/c71-grafana/publication/vulnerabilities.json', 'b723cc3927abd59593a2be73eeeb837e947b13d2b7896102a1b2a2f8a7c4c38f'],
  ['infrastructure/runtime-security/proofs/c74-keycloak/publication/registry-attestation-0-payload-0.json', '77a079a43b17493bff1612192983db3ed4262e39e6d01b5e9387da9908c8d2d1'],
  ['infrastructure/runtime-security/proofs/c74-keycloak/anonymous/registry-attestation-0-payload-0.json', '77a079a43b17493bff1612192983db3ed4262e39e6d01b5e9387da9908c8d2d1'],
  ['infrastructure/runtime-security/proofs/c74-keycloak/publication/vulnerabilities.sbom.cdx.json', 'ffcc0b5daf9b344cf2459b4f567ae2ef5c4452283c369e9aa656ae0c35cef940'],
  ['infrastructure/runtime-security/proofs/c74-keycloak/publication/vulnerabilities.json', '97430d266dc7f6891482511900d23fee56792d6b85e2b9368c54d74ad1c7874c'],
  ['infrastructure/runtime-security/proofs/c71-keycloak/publication/registry-attestation-0-payload-0.json', '2e7decc4d2ec9a12fcf9dda3786cd47842a0a111785913c1e7d5e4c2d3b5f9df'],
  ['infrastructure/runtime-security/proofs/c71-keycloak/anonymous/registry-attestation-0-payload-0.json', '2e7decc4d2ec9a12fcf9dda3786cd47842a0a111785913c1e7d5e4c2d3b5f9df'],
  ['infrastructure/runtime-security/proofs/c71-keycloak/publication/vulnerabilities.sbom.cdx.json', 'fda3a60a7e3d308ea8348f367dd637de10e4766921f36f5930ad2a6b1a28cb36'],
  ['infrastructure/runtime-security/proofs/c71-keycloak/publication/vulnerabilities.json', '53fc794637dbb1dc97c57c6778eb4779140a26970b813460b364de69c72ad49c'],
  ['infrastructure/runtime-security/proofs/c66-keycloak/publication/registry-attestation-0-payload-0.json', 'c479558f938d2aa69188b965ae5e46f6c25e206ec69d85182e294fede4ca517f'],
  ['infrastructure/runtime-security/proofs/c66-keycloak/anonymous/registry-attestation-0-payload-0.json', 'c479558f938d2aa69188b965ae5e46f6c25e206ec69d85182e294fede4ca517f'],
  ['infrastructure/runtime-security/proofs/c66-keycloak/publication/vulnerabilities.json', 'cdeceb2244920c668737f42f79b5622af758f675e435d6a623e4fcd43e168b2b'],
  ['infrastructure/runtime-security/proofs/c66-keycloak/publication/vulnerabilities.sbom.cdx.json', 'fe93e1ecd0865f8b95d6984306d8285087543ce582fad4e26fe9635306b7be63'],
  ["infrastructure/runtime-security/proofs/c55-alloy/anonymous/registry-attestation-0-payload-0.json", "5b180e666e43498271534b6f9787ae30b6d59714a36412c1a9d942884cfd4964"],
  ["infrastructure/runtime-security/proofs/c55-alloy/publication/registry-attestation-0-payload-0.json", "5b180e666e43498271534b6f9787ae30b6d59714a36412c1a9d942884cfd4964"],
  ["infrastructure/runtime-security/proofs/c55-alloy/publication/vulnerabilities.json", "f3c369c9c4c7149eb99524142d43b57e26a06d75e23e3d0683d5825baecb6a44"],
  ["infrastructure/runtime-security/proofs/c55-grafana/publication/vulnerabilities.sbom.cdx.json", "b247c5a5ddc5f671f4d751a6ca5c14121a2bfeddc1a44d11832072720bd83197"],
  ["infrastructure/runtime-security/proofs/c50-grafana/publication/vulnerabilities.json", "db4eb2d77e518dd32795896baccbcc963b106c9dfcbe5cfec5ee8642c2b42f21"],
  ["infrastructure/runtime-security/proofs/c50-alloy/publication/vulnerabilities.sbom.cdx.json", "78eac3613dc4bd4278e928549a6ecfd639494ffbb6a3489f60d4dd598c774c8f"],
  ["infrastructure/runtime-security/proofs/c50-alloy/publication/vulnerabilities.json", "51a2a9b6d518ac81ccb0625b0648bee6cbec4f3d9f847fb2da12d2c9ad084dba"],
  ["infrastructure/runtime-security/proofs/c50-grafana/publication/registry-attestation-0-payload-0.json", "77cf45521c340f04fc894caa3b9fa06acce37827ef1392e0e23a056094d86f3e"],
  ["infrastructure/runtime-security/proofs/c50-grafana/anonymous/registry-attestation-0-payload-0.json", "77cf45521c340f04fc894caa3b9fa06acce37827ef1392e0e23a056094d86f3e"],
  ["infrastructure/runtime-security/proofs/c50-alloy/publication/registry-attestation-0-payload-0.json", "0b6765cd1d12f2e169e3409ec7aef59638fd480841074026e77f47d910548d79"],
  ["infrastructure/runtime-security/proofs/c50-alloy/anonymous/registry-attestation-0-payload-0.json", "0b6765cd1d12f2e169e3409ec7aef59638fd480841074026e77f47d910548d79"],
  ["infrastructure/runtime-security/proofs/c50-grafana/publication/vulnerabilities.sbom.cdx.json", "903008f4641dc5722f314cd22673b1cae36ec2efd19f37f659bb02b9a680b5fc"],
  ["infrastructure/runtime-security/proofs/c48-keycloak/publication/registry-attestation-0-payload-0.json", "efaa0ffa79581f91289fa34ef9b7ab99dfa775a56685f38379213d2179f6c3e2"],
  ["infrastructure/runtime-security/proofs/c48-keycloak/anonymous/registry-attestation-0-payload-0.json", "efaa0ffa79581f91289fa34ef9b7ab99dfa775a56685f38379213d2179f6c3e2"],
  ["infrastructure/runtime-security/proofs/c48-keycloak/publication/vulnerabilities.json", "dac0c359e05677b7e7cb3af6c9450992a84d05c469cd03dd94354b9f28663d76"],
  ["infrastructure/runtime-security/proofs/c48-alloy/publication/registry-attestation-0-payload-0.json", "ca79e84faea42276568e02bf194d7ac481a4cc2b0190877d2fab5b83a937eafb"],
  ["infrastructure/runtime-security/proofs/c48-alloy/anonymous/registry-attestation-0-payload-0.json", "ca79e84faea42276568e02bf194d7ac481a4cc2b0190877d2fab5b83a937eafb"],
  ["infrastructure/runtime-security/proofs/c48-alloy/publication/vulnerabilities.json", "9c9e5c9f56ad2a4955bdcf668a3809d83b8995f87ea27803db715483e89a3424"],
  ["infrastructure/runtime-security/proofs/c45-keycloak/publication/registry-attestation-0-payload-0.json", "bae2df73caa62439199ea583d86a71b631dc4d40188cbc5e1e35c489c15d6270"],
  ["infrastructure/runtime-security/proofs/c45-keycloak/anonymous/registry-attestation-0-payload-0.json", "bae2df73caa62439199ea583d86a71b631dc4d40188cbc5e1e35c489c15d6270"],
  ['infrastructure/runtime-security/proofs/c43-keycloak/publication/registry-attestation-0-payload-0.json', '3394b868268b572422560b783b27dffeac05c73b812d094bd506df821b80e55f'],
  ['infrastructure/runtime-security/proofs/c43-keycloak/anonymous/registry-attestation-0-payload-0.json', '3394b868268b572422560b783b27dffeac05c73b812d094bd506df821b80e55f'],
  ['infrastructure/runtime-security/proofs/c40-node/acceptance/published-smoke.json',
    '18f2e12ff4386b3d5122f7fa0b4741e4bb4f59dfcdcb7ab665dbbb5c770a7981'],
]);

// Registered OS package overlays bind their compressed public payloads in their reviewed spec.
for (const [path, digest] of overlayCompressedProofs(COMPRESSED_PROOFS)) COMPRESSED_PROOFS.set(path, digest);

export async function resolveActivationManifest(image, entry, manifestBytes, proof) {
  if (['mc', 'minio'].includes(image.component)) assert.ok(entry.manifest, 'activation_versioned_manifest_required');
  if (entry.manifest === undefined) return { image, manifestBytes, manifestSet: 'baseline' };
  assert.ok(entry.manifest && typeof entry.manifest === 'object', 'activation_versioned_manifest_missing');
  assert.deepEqual(Object.keys(entry.manifest).sort(), ['path', 'sha256'], 'activation_versioned_manifest_fields');
  const selected = reviewedImageSetForComponent(image.component, entry.manifest.path);
  assert.equal(entry.manifest.path, selected.path, 'activation_versioned_manifest_path');
  const loaded = await proof(entry.manifest);
  const manifest = validateReviewedImageSet(selected.name, loaded.bytes, manifestBytes);
  const [publicationImage] = validateManifest(manifest);
  assert.equal(publicationImage.sourceBeforeRef, image.sourceBeforeRef, 'activation_versioned_source_mismatch');
  assert.deepEqual(publicationImage.defaultReferencesBefore, image.defaultReferencesBefore, 'activation_versioned_coverage_mismatch');
  return { image: publicationImage, manifestBytes: loaded.bytes, manifestSet: selected.name };
}

const rawC75 = new Set(['c75-keycloak','c75-certbot','c75-phpmyadmin']);
const rawC72 = new Set(['nginx','certbot','phpmyadmin','node','mc','minio','loki','prometheus','tempo','dozzle']);
export async function validateUnadjudicatedActivationScan(publication, publicationPath, read) {
  const nodeRuntime = publication.component === 'node' && publication.manifestSet === 'c70-node';
  const c71=publication.manifestSet === 'c71-'+publication.component
    && ['keycloak','loki','prometheus','phpmyadmin','tempo'].includes(publication.component);
  const c72=publication.manifestSet === 'c72-'+publication.component && rawC72.has(publication.component);
  const c74 = publication.component === 'keycloak' && publication.manifestSet === 'c74-keycloak';
  const c75 = publication.manifestSet === 'c75-' + publication.component && rawC75.has(publication.manifestSet);
  const c77 = publication.component === 'alloy' && publication.manifestSet === 'c77-alloy';
  const c78 = isCompactC78(publication.component, publication.manifestSet);
  assert.ok(c78 || c77 || c75 || c74 || c72 || c71 || nodeRuntime || ['mc', 'minio'].includes(publication.component) || publication.component === 'keycloak'
    && publication.manifestSet === 'c66-keycloak', 'activation_raw_scan_component');
  const directory = dirname(publicationPath).replaceAll('\\', '/');
  const [rawBytes, receiptBytes, triageBytes] = await Promise.all([
    read(directory + '/vulnerabilities.json'), read(directory + '/vulnerabilities.adjudications.json'),
    read(directory + '/vulnerabilities.triage.json')]);
  const raw = JSON.parse(rawBytes), receipt = JSON.parse(receiptBytes), triage = JSON.parse(triageBytes);
  // These fields are already emitted by scan.mjs. Do not rewrite historical
  // publication receipts or invent a security.imageId/raw-hash field in them.
  assert.equal(receipt.schema, 'otziv-image-adjudication-v1', 'activation_raw_scan_receipt_schema');
  assert.equal(receipt.rawReportSha256, sha256(rawBytes), 'activation_raw_scan_hash');
  assert.equal(receipt.imageConfigId, publication.imageId, 'activation_raw_scan_receipt_image');
  assert.ok([publication.imageId, publication.reference.split('@')[1]].includes(receipt.immutableImageId), 'activation_raw_scan_inspected_image');
  assert.equal(receipt.rawReportModified, false, 'activation_raw_scan_modified');
  assert.equal(receipt.status, 'NOT_APPLICABLE', 'activation_raw_scan_adjudication');
  assert.deepEqual(receipt.decisions, [], 'activation_raw_scan_adjudication');
  assert.equal(triage.schema, 'otziv-runtime-triage-v1', 'activation_raw_scan_triage_schema');
  assert.equal(triage.reportSHA256, sha256(rawBytes), 'activation_raw_scan_triage_hash');
  assert.equal(triage.imageId, publication.imageId, 'activation_raw_scan_triage_image');
  assert.equal(raw.Metadata?.ImageID, publication.imageId, 'activation_raw_scan_image');
  assert.equal(triage.scanCreatedAt, raw.CreatedAt, 'activation_raw_scan_created_at');
  const actual = summarizeReport(raw);
  const applicationPackageType = { alloy: 'gobinary', keycloak: 'jar', node: 'node-pkg', mc: 'gobinary', minio: 'gobinary',
    certbot:'python-pkg', phpmyadmin:'composer-vendor', loki:'gobinary', prometheus:'gobinary', tempo:'gobinary' }[publication.component];
  const hasOs=raw.Results.some(result => result.Class === 'os-pkgs' && result.Packages?.length > 0);
  if (c72 && publication.component === 'nginx') {
    assert.ok(hasOs && raw.Results.some(row=>row.Type==='alpine' && row.Packages?.some(pkg=>pkg.Name==='nginx')));
  } else if (c72 && publication.component === 'dozzle') {
    assert.ok(raw.Results.some(row=>row.Type==='gobinary' && row.Target==='dozzle' && row.Packages?.length>50));
  } else if (['c71-prometheus','c72-prometheus','c78-prometheus'].includes(publication.manifestSet)) {
    // The minimal Prometheus base reports the server and promtool, no distribution package manager.
    assert.deepEqual(raw.Results.map(row=>row.Target).sort(),['bin/prometheus','bin/promtool']);
    assert.ok(raw.Results.every(row=>row.Type==='gobinary' && row.Packages?.length>100));
  } else {
    assert.ok(hasOs && raw.Results.some(result => result.Type === applicationPackageType && result.Packages?.length > 0),
      'activation_raw_scan_coverage');
  }
  if (c78) {
    const base = 'infrastructure/runtime-security/proofs/c72-' + publication.component + '/publication/';
    const prior = JSON.parse(await read(base + 'vulnerabilities.json'));
    const inventory = report => report.Results.flatMap(row => (row.Packages || []).map(pkg =>
      JSON.stringify([row.Class, row.Type, row.Target, pkg.Name, pkg.Version]))).sort();
    assert.deepEqual(inventory(raw), inventory(prior), 'c78_package_change');
  }
  if (c72 || c78) {
    assert.ok(!receipt.owner && !publication.security.ownerAcceptedFixedHighOrCritical,'c72_owner_exception');
    for (const result of raw.Results.filter(row=>row.Type==='gobinary')) {
      assert.ok(result.Packages.some(pkg=>pkg.Name==='stdlib' && pkg.Version==='v1.27.5'), 'c72_go_version');
      for (const pkg of result.Packages.filter(pkg=>pkg.Name==='golang.org/x/net'))
        assert.equal(pkg.Version,'v0.64.0','c72_network_module');
    }
  }
  if (c75) {
    assert.ok(!receipt.owner && !publication.security.ownerAcceptedFixedHighOrCritical, 'c75_owner_exception');
    assert.deepEqual(triage, buildTriage(raw, rawBytes), 'c75_raw_scan_triage');
    const packages = raw.Results.flatMap(row => row.Packages || []);
    const exact = (name, version) =>
      assert.deepEqual(packages.filter(p => p.Name === name).map(p => p.Version), [version], 'c75_package_' + name);
    if (publication.component === 'keycloak') {
      exact('org.keycloak:keycloak-services', '26.8.4');
      exact('org.keycloak:keycloak-admin-cli', '26.8.4');
    } else {
      exact('sqlite-libs', '3.54.1-r2');
      const base = 'infrastructure/runtime-security/proofs/c72-' + publication.component + '/publication/';
      const prev = JSON.parse(await read(base + 'vulnerabilities.json'));
      const inventory = report => report.Results.flatMap(result =>
        (result.Packages || []).map(p => result.Type + '/' + p.Name + '@' + p.Version)).sort();
      const expected = inventory(prev);
      const sqlite = expected.indexOf('alpine/sqlite-libs@3.54.1-r1');
      assert.ok(sqlite >= 0, 'c75_sqlite_base');
      expected[sqlite] = 'alpine/sqlite-libs@3.54.1-r2';
      assert.deepEqual(inventory(raw), expected.sort(), 'c75_unrelated_package_change');
    }
  }
  if (c71 || c74) {
    assert.ok(!receipt.owner && !publication.security.ownerAcceptedFixedHighOrCritical,'c71_owner_exception');
    assert.deepEqual(triage,buildTriage(raw,rawBytes),'c71_raw_scan_triage');
  }
  const summary = publication.security;
  for (const [key, value] of Object.entries(actual)) assert.equal(summary[key], value, 'activation_raw_scan_summary_' + key);
  // These candidates have no reviewed exception for HIGH or CRITICAL findings.
  assert.equal(actual.high + actual.critical, 0, 'activation_raw_scan_findings');
  if (c72 || c78) assert.deepEqual(triage,buildTriage(raw,rawBytes),'c72_raw_scan_triage');
  if (c77) {
    assert.ok(!receipt.owner && !summary.ownerAcceptedFixedHighOrCritical, 'c77_owner_exception');
    assert.equal(receipt.alloy?.status, 'NOT_APPLICABLE', 'c77_adjudication');
    assert.equal(receipt.alloy.rawReportSha256, sha256(rawBytes), 'c77_raw_hash');
    assert.equal(receipt.alloy.imageConfigId, publication.imageId, 'c77_scan_image');
    assert.equal(receipt.alloy.rawReportModified, false, 'c77_modified_scan');
    assert.deepEqual(receipt.alloy.decisions, [], 'c77_decisions');
    assert.deepEqual(triage, buildTriage(raw, rawBytes), 'c77_raw_triage');
    validateAlloyC77Inventory(raw);
  }
  assert.deepEqual(triage.findings, [], 'activation_raw_scan_triage_findings');
  for (const key of ['adjudicatedFixedHighOrCritical', 'effectiveBlockingFixedHighOrCritical',
    'adjudicatedAbsentFixedHighOrCritical', 'adjudicatedAbsentUnfixedHighOrCritical', 'effectiveUnfixedHighOrCritical']) {
    assert.equal(summary[key], 0, 'activation_raw_scan_effective_counts');
  }
  assert.equal(summary.result, 'PASS', 'activation_raw_scan_failed');
  assert.equal(summary.unresolvedRiskReview, 'NONE', 'activation_raw_scan_unresolved');
  assert.equal(summary.scannerImage, TRIVY_IMAGE, 'activation_raw_scan_scanner');
  if (nodeRuntime) {
    assert.ok(!receipt.owner && !summary.ownerAcceptedFixedHighOrCritical, 'c70_owner_exception');
    await validateC70NodeInventory(raw, read);
  }
}

export async function validateAlloyC43ActivationScan(publication, publicationPath, read, generation = 'c43') {
  assert.ok(['c43', 'c55', 'c71', 'c72'].includes(generation), 'activation_alloy_generation');
  assert.equal(publication.component, 'alloy', 'activation_alloy_c43_component');
  const directory = dirname(publicationPath).replaceAll('\\', '/');
  const [rawBytes, receiptBytes] = await Promise.all([
    read(directory + '/vulnerabilities.json'), read(directory + '/vulnerabilities.adjudications.json')]);
  const raw = JSON.parse(rawBytes), receipt = JSON.parse(receiptBytes).alloy;
  assert.equal(raw.Metadata?.ImageID, publication.imageId, 'activation_alloy_c43_report_image');
  const labels = raw.Metadata?.ImageConfig?.config?.Labels;
  assert.equal(labels?.['com.otziv.security.proof'], generation === 'c43' ? C43_ALLOY_PROOF_LABEL : 'alloy-daemon-' + generation, 'activation_alloy_c43_proof_label');
  assert.equal(labels?.['org.opencontainers.image.source'], 'https://github.com/grafana/alloy', 'activation_alloy_c43_source');
  assert.equal(labels?.['org.opencontainers.image.revision'], 'becfd489a7bb459c0496893b555fb87a003296b1', 'activation_alloy_c43_revision');
  assert.equal(labels?.['org.opencontainers.image.version'], '1.19.2-otziv.4', 'activation_alloy_c43_version');
  assert.equal(receipt?.schema, 'otziv-alloy-c43-adjudication-v1', 'activation_alloy_c43_receipt_schema');
  assert.equal(receipt.status, 'EXACT_BINARY_AFFECTED_CODE_ABSENT', 'activation_alloy_c43_not_proven');
  assert.equal(receipt.rawReportSha256, sha256(rawBytes), 'activation_alloy_c43_report_hash');
  assert.equal(receipt.imageConfigId, publication.imageId, 'activation_alloy_c43_receipt_image');
  assert.ok([publication.imageId, publication.reference.split('@')[1]].includes(receipt.immutableImageId),
    'activation_alloy_c43_inspected_image');
  assert.equal(receipt.rawReportModified, false, 'activation_alloy_c43_raw_modified');
  assert.equal(receipt.inspectedBinaryExecuted, false, 'activation_alloy_c43_binary_executed');
  assert.equal(receipt.buildInfoReader, generation === 'c72' ? C72_ALLOY_BUILD_INFO_READER : generation === 'c43' ? C43_ALLOY_BUILD_INFO_READER : C55_ALLOY_BUILD_INFO_READER, 'activation_alloy_c43_reader');
  assert.equal(receipt.goJoseVersion, 'v4.1.6', 'activation_alloy_c43_go_jose');
  for (const key of ['binarySha256', 'functionNamesSha256', 'closureSha256', 'buildInfoSha256'])
    assert.match(receipt[key] || '', /^[a-f0-9]{64}$/, 'activation_alloy_c43_' + key);
  assert.ok(receipt.functionCount > 1000 && receipt.clientFunctions > 0 && receipt.packageCount > 1000,
    'activation_alloy_c43_positive_controls');
  assert.equal(receipt.daemonFunctions, 0, 'activation_alloy_c43_daemon_functions');
  assert.equal(receipt.daemonPackages, 0, 'activation_alloy_c43_daemon_packages');
  assert.deepEqual(receipt.decisions.map(item => item.cve).sort(),
    ['CVE-2026-41567', 'CVE-2026-42306'], 'activation_alloy_c43_cve_scope');
  for (const decision of receipt.decisions) {
    const result = raw.Results?.[decision.resultIndex];
    const finding = result?.Vulnerabilities?.[decision.findingIndex];
    assert.equal(result?.Type, 'gobinary', 'activation_alloy_c43_result_type');
    assert.equal(result?.Target, 'usr/bin/alloy', 'activation_alloy_c43_target');
    assert.equal(decision.target, result.Target, 'activation_alloy_c43_decision_target');
    assert.equal(decision.cve, finding?.VulnerabilityID, 'activation_alloy_c43_decision_cve');
    assert.equal(decision.package, finding?.PkgName, 'activation_alloy_c43_decision_package');
    assert.equal(decision.version, finding?.InstalledVersion, 'activation_alloy_c43_decision_version');
    assert.equal(decision.package, 'github.com/docker/docker', 'activation_alloy_c43_module');
    assert.equal(decision.version, 'v28.5.2+incompatible', 'activation_alloy_c43_module_version');
    assert.equal(decision.state, 'not_affected', 'activation_alloy_c43_decision_state');
    assert.equal(decision.justification, 'vulnerable_code_not_present', 'activation_alloy_c43_justification');
    assert.equal(decision.fixedHighOrCritical,
      ['HIGH', 'CRITICAL'].includes(finding.Severity) && Boolean(finding.FixedVersion),
      'activation_alloy_c43_fixed_classification');
    assert.equal(decision.unfixedHighOrCritical,
      ['HIGH', 'CRITICAL'].includes(finding.Severity) && !finding.FixedVersion,
      'activation_alloy_c43_unfixed_classification');
  }
  const expected = { ...combinedScanSummary(summarizeReport(raw), { alloy: receipt }), scannerImage: TRIVY_IMAGE };
  assert.deepEqual(publication.security, expected, 'activation_alloy_c43_summary');
  assert.equal(expected.result, 'PASS', 'activation_alloy_c43_security_failed');
  assert.equal(expected.unresolvedRiskReview, 'NONE', 'activation_alloy_c43_unresolved');
}

export function assertGrafanaC30KinOpenApi(raw) {
  const grafana = (raw.Results || []).filter(result => result.Type === 'gobinary' &&
    result.Target === 'usr/share/grafana/bin/grafana');
  assert.equal(grafana.length, 1, 'activation_grafana_c30_binary_coverage');
  const modules = (grafana[0].Packages || []).filter(pkg => pkg.Name === 'github.com/getkin/kin-openapi');
  assert.equal(modules.length, 1, 'activation_grafana_c30_kin_openapi_coverage');
  assert.equal(modules[0].Version, 'v0.149.0', 'activation_grafana_c30_kin_openapi_version');
}

export async function validateGrafanaC43ActivationScan(publication, publicationPath, read, generation = 'c43') {
  assert.ok(['c43', 'c50', 'c55', 'c68', 'c71', 'c72'].includes(generation), 'activation_grafana_review_generation');
  assert.equal(publication.component, 'grafana', 'activation_grafana_c43_component');
  const directory = dirname(publicationPath).replaceAll('\\', '/');
  const [rawBytes, receiptBytes] = await Promise.all([
    read(directory + '/vulnerabilities.json'), read(directory + '/vulnerabilities.adjudications.json')]);
  const raw = JSON.parse(rawBytes), receipt = JSON.parse(receiptBytes);
  // C68 overlays only Alpine packages on the C55 Grafana binary, so the C55 review applies.
  const { review, reviewSha256 } = await loadReviewedProof(generation === 'c68' ? 'c55' : generation);
  assert.equal(raw.Metadata?.ImageID, publication.imageId, 'activation_grafana_c43_report_image');
  assertGrafanaC30KinOpenApi(raw);
  assert.equal(receipt?.schema, 'otziv-image-adjudication-v1', 'activation_grafana_c43_schema');
  assert.equal(receipt.status, 'EXACT_BINARY_FIXED_CODE_PROVEN', 'activation_grafana_c43_not_proven');
  assert.equal(receipt.alloy?.status, 'NOT_APPLICABLE', 'activation_grafana_c43_alloy_scope');
  assert.deepEqual(receipt.alloy.decisions, [], 'activation_grafana_c43_alloy_decisions');
  assert.equal(receipt.reviewSha256, reviewSha256, 'activation_grafana_c43_review_changed');
  assert.equal(receipt.rawReportSha256, sha256(rawBytes), 'activation_grafana_c43_raw_changed');
  assert.equal(receipt.imageConfigId, publication.imageId, 'activation_grafana_c43_receipt_image');
  assert.ok([publication.imageId, publication.reference.split('@')[1]].includes(receipt.immutableImageId),
    'activation_grafana_c43_inspected_image');
  assert.equal(receipt.binarySha256, review.binary.sha256, 'activation_grafana_c43_binary');
  assert.equal(receipt.canonicalBuildInfoSha256, review.binary.canonicalBuildInfoSha256,
    'activation_grafana_c43_build_info');
  assert.equal(receipt.buildInfoReader, review.binary.buildInfoReader, 'activation_grafana_c43_reader');
  assert.equal(receipt.rawReportModified, false, 'activation_grafana_c43_raw_modified');
  assert.equal(receipt.inspectedBinaryExecuted, false, 'activation_grafana_c43_binary_executed');
  assert.deepEqual(receipt.module, review.module, 'activation_grafana_c43_module');
  assert.deepEqual(receipt.decisions, matchingFindings(raw, review), 'activation_grafana_c43_decisions');
  assert.equal(receipt.decisions.length, 2, 'activation_grafana_c43_scope');
  // Only the C68 publication can carry the owner's OpenFGA acceptance of that binary.
  const openfga = generation === 'c68' ? receipt.openfga ?? null : null;
  const expected = { ...combinedScanSummary(summarizeReport(raw),
    { grafana: receipt, alloy: receipt.alloy, openfga }), scannerImage: TRIVY_IMAGE };
  assert.deepEqual(publication.security, expected, 'activation_grafana_c43_summary');
  assert.equal(expected.result, 'PASS', 'activation_grafana_c43_security_failed');
  assert.equal(expected.effectiveBlockingFixedHighOrCritical, 0, 'activation_grafana_c43_fixed_findings');
  assert.equal(expected.unresolvedRiskReview, 'NONE', 'activation_grafana_c43_unresolved');
}

// One activation, for example the CI issuer fixture, replays under the same PostgreSQL review renewal.
export async function validateActivation(...args) {
  return withPostgresReviewRenewal(() => validateActivationReplayed(...args));
}

async function validateActivationReplayed(image, entry, manifestBytes, read) {
  assert.equal(entry.component, image.component, 'activation_component_mismatch');
  assert.match(entry.commit || '', /^[a-f0-9]{40}$/, 'activation_commit_missing');
  for (const key of ['run', 'attempt']) assert.match(entry[key] || '', /^[1-9][0-9]*$/, 'activation_run_missing');
  async function proof(input) {
    assert.ok(input && typeof input.path === 'string', 'activation_proof_path_missing');
    assert.match(input.sha256 || '', /^[a-f0-9]{64}$/, 'activation_proof_hash_missing');
    const bytes = await read(input.path);
    assert.equal(sha256(bytes), input.sha256, 'activation_proof_hash_mismatch');
    return { bytes, value: JSON.parse(bytes) };
  }
  const selected = await resolveActivationManifest(image, entry, manifestBytes, proof);
  assert.ok(!SUPERSEDED_MONITORING_SETS.has(selected.manifestSet), 'activation_superseded_monitoring_generation');
  const publicationImage = selected.image;
  const publication = await proof(entry.publication);
  const anonymous = await proof(entry.anonymous);
  const identity = { commit: entry.commit, run: entry.run, attempt: entry.attempt };
  const digest = validatePublication(publication.value, identity, publicationImage, sha256(selected.manifestBytes), selected.manifestSet);
  if (selected.manifestSet === 'c72-postgres') {
    await validateC72Acceptance(entry,read);
  } else if (selected.manifestSet === 'c71-postgres') {
    await validateC71Acceptance(entry,read);
  } else if (selected.manifestSet === 'c69-postgres') {
    await validateC69Acceptance(entry,read);
  } else if (selected.manifestSet === 'c64-postgres') {
    await validateC64Acceptance(entry,read);
  } else if (selected.manifestSet === 'c58-postgres') {
    await validateC58Acceptance(entry,read);
  } else if (selected.manifestSet === 'c54-postgres') {
    await validateC54Acceptance(entry,read);
  } else if (selected.manifestSet === 'c51-postgres') {
    await validatePostgresC51Acceptance(entry, read);
  } else if (selected.manifestSet === 'c36-postgres') {
    await validatePostgresC36Acceptance(entry, read);
  } else if (publicationImage.component === 'postgres' && selected.manifestSet !== 'c23-postgres') {
    await validatePostgresActivationScan(publication.value, entry.publication.path, read);
  }
  const compactC78 = isCompactC78(publicationImage.component, selected.manifestSet);
  if (compactC78 || selected.manifestSet === 'c77-alloy' || rawC75.has(selected.manifestSet)
      || (selected.manifestSet === 'c72-'+publicationImage.component && rawC72.has(publicationImage.component))
      || ['mc', 'minio'].includes(publicationImage.component) || ['c66-keycloak', 'c71-keycloak', 'c74-keycloak', 'c70-node', 'c71-phpmyadmin', 'c71-prometheus', 'c71-loki', 'c71-tempo'].includes(selected.manifestSet)) {
    await validateUnadjudicatedActivationScan(publication.value, entry.publication.path, read);
  }
  if (selected.manifestSet === 'c75-keycloak') await validateC75Issuer(entry,publication.value,read);
  if (selected.manifestSet === 'c74-keycloak') await validateC74Issuer(entry,publication.value,read);
  if (selected.manifestSet === 'c71-keycloak') await validateC71Issuer(entry,publication.value,read);
  if (selected.manifestSet === 'c66-keycloak') {
    await validateC66Acceptance(entry, publication.value, read, validateActivation);
  }
  if (selected.manifestSet === 'c43-alloy') {
    await validateAlloyC43ActivationScan(publication.value, entry.publication.path, read);
  }
  if (['c43-grafana', 'c44-grafana', 'c49-grafana'].includes(selected.manifestSet)) {
    await validateGrafanaC43ActivationScan(publication.value, entry.publication.path, read);
  }
  if (selected.manifestSet === 'c50-grafana') {
    await validateGrafanaC43ActivationScan(publication.value, entry.publication.path, read, 'c50');
  }
  if (selected.manifestSet === 'c50-alloy') {
    await validateAlloyC43ActivationScan(publication.value, entry.publication.path, read);
  }
  if (selected.manifestSet.startsWith('c50-')) {
    await validateC50ActivationScan(publication.value, entry.publication.path, read);
  }
  // C76 repackages the C72 filesystem. Replay the exact binary checks on
  // the new reports, then compare the parent and candidate OCI descriptors.
  if (compactC78 || ['c76-grafana', 'c76-alloy', 'c77-alloy'].includes(selected.manifestSet)) {
    await validateCompactMonitoring(publicationImage, publication.value, read);
  }
  if (['c72-grafana', 'c76-grafana'].includes(selected.manifestSet)) {
    await validateGrafanaC43ActivationScan(publication.value, entry.publication.path, read, 'c72');
  }
  if (selected.manifestSet === 'c71-grafana') {
    await validateGrafanaC43ActivationScan(publication.value, entry.publication.path, read, 'c71');
  }
  if (selected.manifestSet === 'c55-grafana') {
    await validateGrafanaC43ActivationScan(publication.value, entry.publication.path, read, 'c55');
  }
  if (['c72-alloy', 'c76-alloy'].includes(selected.manifestSet)) {
    await validateAlloyC43ActivationScan(publication.value, entry.publication.path, read, 'c72');
  }
  if (selected.manifestSet === 'c71-alloy') {
    await validateAlloyC43ActivationScan(publication.value, entry.publication.path, read, 'c71');
  }
  if (selected.manifestSet === 'c55-alloy') {
    await validateAlloyC43ActivationScan(publication.value, entry.publication.path, read, 'c55');
  }
  if (['c65-nginx', 'c65-phpmyadmin'].includes(selected.manifestSet)) {
    await validateC65ActivationScan(publication.value, entry.publication.path, read);
  }
  if (selected.manifestSet === 'c68-grafana') {
    await validateGrafanaC43ActivationScan(publication.value, entry.publication.path, read, 'c68');
  }
  if (selected.manifestSet.startsWith('c68-')) {
    await validateC68ActivationScan(publication.value, entry.publication.path, read);
  }
  if (['c61-nginx', 'c61-phpmyadmin'].includes(selected.manifestSet)) {
    await validateC61ActivationScan(publication.value, entry.publication.path, read);
  }
  if (selected.manifestSet === 'c59-nginx') {
    await validateC59ActivationScan(publication.value, entry.publication.path, read);
  }
  if (selected.manifestSet.startsWith('c55-')) {
    await validateC55ActivationScan(publication.value, entry.publication.path, read);
  }
  if (selected.manifestSet === 'c43-keycloak') {
    await validateGuavaC43Activation(publication.value, entry, read, validateActivation);
  }
  if (selected.manifestSet === 'c45-keycloak') {
    await validateBrotliC45Activation(publication.value, entry, read, validateActivation);
  }
  if (selected.manifestSet === 'c48-keycloak') {
    await validateAptC48Activation('keycloak', publication.value, entry, read, validateActivation);
  }
  if (selected.manifestSet === 'c48-alloy') {
    await validateAlloyC43ActivationScan(publication.value, entry.publication.path, read);
    await validateAptC48Activation('alloy', publication.value, entry, read, validateActivation);
  }
  const overlay = overlayForSet(selected.manifestSet);
  if (overlay) {
    if (overlay.alloyAdjudication === 'c43') await validateAlloyC43ActivationScan(publication.value, entry.publication.path, read);
    assert.equal(overlay.status, 'accepted', 'overlay_runtime_and_data_acceptance_required');
    await validateOverlayActivation(overlay, publication.value, entry, read, validateActivation);
  }
  if (requiresKeycloakDependencyProof(publicationImage)) {
    const checked = checkKeycloakRuntimeDependencies(
      await read(dirname(entry.publication.path).replaceAll('\\', '/') + '/vulnerabilities.json'), publication.value.imageId);
    assert.deepEqual(checked, publication.value.knownRuntimeDependencies, 'activation_known_dependencies_changed');
  }
  if (['c14-keycloak', 'c15-keycloak'].includes(selected.manifestSet)) {
    await validatePublishedKeycloakMigrationAcceptance(publication.value, entry, read);
  }
  if (selected.manifestSet === 'c19-keycloak') await validateKeycloakC19Acceptance(publication.value, entry, read);
  if (selected.manifestSet === 'c22-keycloak') await validateKeycloakC22Acceptance(publication.value, entry, read);
  if (['c23-postgres','c23-keycloak','c23-alloy'].includes(selected.manifestSet)) {
    await validateSslRefreshActivation(publication.value, entry, read, validateActivation);
  }
  if(selected.manifestSet==='c24-keycloak')await validateJacksonRefreshActivation(publication.value,entry,read,validateActivation);
  if(selected.manifestSet==='c26-keycloak')await validateJacksonCoreRefreshActivation(publication.value,entry,read,validateActivation);
  if(selected.manifestSet==='c35-keycloak')await validateVertxC35Activation(publication.value,entry,read,validateActivation);
  assert.equal(entry.reference, publication.value.reference, 'activation_registered_reference_mismatch');
  assert.equal(publication.value.security.effectiveBlockingFixedHighOrCritical, 0, 'activation_security_severity_mismatch');
  assert.equal(publication.value.security.unresolvedRiskReview, 'NONE', 'activation_unresolved_security_review');
  assert.equal(entry.securityReassessment, undefined, 'activation_unnecessary_reassessment');
  const downloaded = anonymous.value;
  assertPublicationSet(downloaded, selected.manifestSet);
  assert.equal(downloaded.schema, 'otziv-anonymous-download-v1', 'activation_anonymous_schema');
  assert.equal(downloaded.result, 'PASS', 'activation_anonymous_not_passed');
  for (const key of ['commit', 'run', 'attempt']) assert.equal(downloaded[key], identity[key], 'activation_anonymous_identity_mismatch');
  assert.equal(downloaded.component, image.component, 'activation_anonymous_component_mismatch');
  assert.equal(downloaded.reference, entry.reference, 'activation_anonymous_reference_mismatch');
  assert.equal(downloaded.imageId, publication.value.imageId, 'activation_anonymous_image_mismatch');
  assert.equal(downloaded.sourcePublicationSha256, sha256(publication.bytes), 'activation_publication_pair_mismatch');
  assert.equal(downloaded.publicDownloadReadiness, 'VERIFIED_ANONYMOUS_DIGEST_PULL', 'activation_anonymous_pull_missing');
  assert.equal(downloaded.platform, 'linux/amd64', 'activation_anonymous_platform_mismatch');
  assert.equal(downloaded.imageAbsentBeforePull, true, 'activation_anonymous_not_fresh');
  assert.equal(downloaded.accountCredentialsUsed, false, 'activation_anonymous_credentials');
  assert.equal(downloaded.dockerCredentialHelpersAvailable, false, 'activation_anonymous_helpers');
  assert.equal(downloaded.dockerTransport, 'unix:///var/run/docker.sock', 'activation_anonymous_transport');
  assert.equal(downloaded.pullExitCode, 0, 'activation_anonymous_pull_failed');
  const expected = { source: SOURCE_REPOSITORY, commit: identity.commit, context: publicationImage.context,
    dockerfile: publicationImage.dockerfile, dockerfileSha256: publicationImage.dockerfileSha256 };
  for (const [document, path] of [[publication.value, entry.publication.path], [downloaded, entry.anonymous.path]]) {
    const blobs = new Map(), names = new Set();
    assert.ok(document.attestationEvidence?.artifacts?.length, 'activation_registry_evidence_missing');
    for (const artifact of document.attestationEvidence.artifacts) {
      assert.match(artifact.file || '', EVIDENCE_FILE, 'activation_registry_filename');
      assert.ok(!names.has(artifact.file), 'activation_registry_duplicate');
      names.add(artifact.file);
      const bytes = await read(dirname(path).replaceAll('\\', '/') + '/' + artifact.file);
      checkedJson(bytes, artifact);
      if (artifact.file === 'registry-amd64-config.json') assert.equal(artifact.digest, publication.value.imageId, 'activation_registry_image_mismatch');
      blobs.set(artifact.digest, bytes);
    }
    const actual = await verifyRegistryEvidence({ digest, expected,
      read: async (kind, hash) => { assert.ok(blobs.has(hash), 'activation_registry_blob_missing'); return blobs.get(hash); },
      retain: async () => {} });
    assert.deepEqual(actual, document.attestationEvidence, 'activation_registry_record_mismatch');
  }
  assert.deepEqual(downloaded.attestationEvidence, publication.value.attestationEvidence, 'activation_registry_pair_mismatch');
  assertPulledImage(JSON.parse(await read(dirname(entry.anonymous.path).replaceAll('\\', '/') + '/anonymous-image-inspect.json')), publication.value);
  return entry.reference;
}

const SSL_REFRESH_KEYCLOAK_MANIFESTS = new Set([
  'infrastructure/runtime-security/reviewed-images-c23-keycloak.json',
  'infrastructure/runtime-security/reviewed-images-c24-keycloak.json',
  'infrastructure/runtime-security/reviewed-images-c26-keycloak.json',
]);

export async function coupleRegisteredKeycloak(readiness, issuer, read) {
  if (issuer?.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c75-keycloak.json')
    return coupleC75(readiness,issuer,read,validateActivation);
  if (issuer?.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c74-keycloak.json')
    return coupleC74(readiness,issuer,read,validateActivation);
  if (readiness?.postgresC72Acceptance) return coupleC72(readiness,issuer,read,validateActivation);
  if (readiness?.postgresC71Acceptance || issuer?.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c71-keycloak.json')
    return coupleC71(readiness,issuer,read,validateActivation);
  // The C66 issuer was accepted with C64 and rehearsed again with the C69 OpenSSL refresh.
  if (issuer?.manifest?.path === passkeyManifest)
    return readiness?.postgresC69Acceptance
      ? coupleC69WithC66(readiness, issuer, read, validateActivation)
      : coupleC64WithC66(readiness, issuer, read, validateActivation);
  // A C51 database transition is accepted only with its own C48 issuer pairing.
  if (readiness?.postgresC51Acceptance)
    return couplePostgresC51WithKeycloakC48(readiness, issuer, read, validateActivation);
  const overlay = overlayForManifest('keycloak', issuer?.manifest?.path);
  if (overlay) return coupleOverlayKeycloak(overlay, readiness, issuer, read, validateActivation);
  if (issuer?.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c48-keycloak.json')
    return couplePostgresC36WithKeycloakC48(readiness, issuer, read, validateActivation);
  if (issuer?.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c45-keycloak.json')
    return couplePostgresC36WithKeycloakC45(readiness, issuer, read, validateActivation);
  if (issuer?.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c43-keycloak.json')
    return couplePostgresC36WithKeycloakC43(readiness, issuer, read, validateActivation);
  if (readiness?.postgresC36Acceptance)
    return couplePostgresC36WithKeycloakC35(readiness, issuer, read, validateActivation);
  if (issuer?.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c35-keycloak.json')
    return coupleVertxC35(readiness, issuer, read, validateActivation);
  if (SSL_REFRESH_KEYCLOAK_MANIFESTS.has(issuer?.manifest?.path))
    return coupleSslRefresh(readiness, issuer, read);
  return coupleKeycloakC22(readiness, issuer, read);
}

// Historical PostgreSQL proofs replayed anywhere in the activation graph read the review renewal of
// 2026-12-05 instead of their September 2026 expiry; every other clock reader keeps the real time.
export async function validateReviewedDefaults(...args) {
  return withPostgresReviewRenewal(() => validateReviewedDefaultsReplayed(...args));
}

async function validateReviewedDefaultsReplayed(rows, manifestBytes, activations, read, includeSupplementalSources = false) {
  assert.equal(typeof includeSupplementalSources, 'boolean', 'activation_supplemental_sources_flag');
  const images = [...validateManifest(JSON.parse(manifestBytes)), ...(includeSupplementalSources ? supplementalReviewedSources() : [])];
  if (activations) assert.equal(activations.schema, 'otziv-reviewed-image-activations-v1', 'activation_index_schema');
  const entries = activations?.images || [];
  assert.ok(Array.isArray(entries), 'activation_index_images');
  if (entries.some(entry => entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c72-postgres.json'))
    selectPostgresC72Fixture(activations, rows);
  else if (entries.some(entry => entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c71-keycloak.json'))
    selectPostgresC71Fixture(activations, rows);
  if (entries.some(entry => entry.component === 'keycloak' && entry.manifest?.path === passkeyManifest)) {
    const postgres = entries.find(entry => entry.component === 'postgres');
    (postgres?.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c69-postgres.json'
      ? selectPostgresC69Fixture : selectPostgresC64Fixture)(activations, rows);
  }
  const registered = new Map();
  const databasePreparations = new Map();
  for (const entry of entries) {
    assert.ok(images.some(image => image.component === entry.component) && !registered.has(entry.component), 'activation_unknown_or_duplicate_component');
    if (DATABASE_HOLD.has(entry.component)) {
      assert.ok(entry.databaseTransition, 'activation_database_coordinated_transition_required');
      const image = images.find(image => image.component === entry.component);
      databasePreparations.set(entry.component, await (entry.component === 'mysql'
        ? validateDatabaseTransitionReadiness(entry, image, read)
        : entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c23-postgres.json'
          ? validateSslRefreshTransition(entry, image, read)
          : entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c72-postgres.json'
            ? validateC72Transition(entry,image,read)
          : entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c71-postgres.json'
            ? validateC71Transition(entry,image,read)
          : entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c69-postgres.json'
            ? validateC69Transition(entry,image,read)
          : entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c64-postgres.json'
            ? validateC64Transition(entry,image,read)
          : entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c58-postgres.json'
            ? validateC58Transition(entry,image,read)
          : entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c54-postgres.json'
            ? validateC54Transition(entry,image,read)
          : entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c51-postgres.json'
            ? validatePostgresC51Transition(entry, image, read)
            : entry.manifest?.path === 'infrastructure/runtime-security/reviewed-images-c36-postgres.json'
              ? validatePostgresC36Transition(entry, image, read)
              : validatePostgresTransitionReadiness(entry, image, read)));
    }
    registered.set(entry.component, entry);
  }
  if (databasePreparations.has('postgres')) {
    const issuer = registered.get('keycloak');
    const coupled = await coupleRegisteredKeycloak(databasePreparations.get('postgres'), issuer, read);
    assertPostgresKeycloakCoupling(coupled, issuer, rows,
      images.find(image => image.component === 'keycloak'));
  }
  const checks = [];
  for (const image of images) {
    assert.ok(image.defaultReferencesBefore?.length, 'reviewed_default_reference_missing');
    const source = inventory([{ path: 'source', text: 'services:\n  image:\n    image: ' + image.sourceBeforeRef + '\n' }])[0].image;
    let published;
    for (const reference of image.defaultReferencesBefore) {
      const matches = rows.filter(row => row.references.some(item => item.path === reference.path && item.service === reference.service));
      assert.equal(matches.length, 1, 'reviewed_default_service_missing_or_duplicate');
      const actual = matches[0].image;
      if (actual !== source) {
        assert.ok(!DATABASE_HOLD.has(image.component) || databasePreparations.has(image.component), 'activation_database_coordinated_transition_required');
        const entry = registered.get(image.component);
        assert.ok(entry, 'reviewed_default_unregistered_reference');
        published ||= await validateActivation(image, entry, manifestBytes, read);
        assert.equal(actual, published, 'reviewed_default_wrong_component_reference');
      }
      checks.push({ component: image.component, path: reference.path, service: reference.service,
        reference: actual, mode: actual === source ? 'EXACT_ORIGINAL_SOURCE' : 'PAIRED_PUBLICATION_AND_ANONYMOUS_EVIDENCE',
        ...(actual !== source && databasePreparations.has(image.component) ? {
          databaseTransition: databasePreparations.get(image.component).mode,
          ordinaryDeploymentUpgradeAuthorized: false,
        } : {}) });
    }
  }
  return checks;
}

// Only oversized OCI statement blobs use this storage representation. The logical
// bytes still pass checkedJson and the complete OCI descriptor chain above.
const PART_BYTES = 4 * 1024 * 1024;
const FILE_GATE_BYTES = 5 * 1024 * 1024;
const PARTS_MANIFEST_BYTES = 4096;
const SPLIT_EVIDENCE_FILE = /^registry-attestation-[0-9]+-payload-[0-9]+\.json$/;

export async function createEvidenceReader(root) {
  root = await realpath(root);
  const allowedRoots = ['infrastructure/runtime-security',
    'infrastructure/keycloak/security-generation/c14-migration-fix',
    'infrastructure/keycloak/security-generation/c15-netty',
    'infrastructure/keycloak/security-generation/c19-bouncycastle'];
  const allowedFiles = ['infrastructure/keycloak/security-generation/Dockerfile.c75',
    'infrastructure/keycloak/security-generation/container-proof.mjs',
    'infrastructure/keycloak/security-generation/image-startup-smoke.mjs',
    'infrastructure/keycloak/security-generation/provision.mjs'];
  const evidenceRoot = await realpath(resolve(root, 'infrastructure/runtime-security'));
  const evidenceRelative = relative(root, evidenceRoot);
  assert.ok(evidenceRelative && !isAbsolute(evidenceRelative) && evidenceRelative !== '..'
    && !evidenceRelative.startsWith('..' + sep)
    && relative(resolve(root, allowedRoots[0]), evidenceRoot) === '', 'activation_evidence_root_symlink_escape');
  function pathInScope(path) {
    assert.ok(typeof path === 'string' && (allowedFiles.includes(path) || allowedRoots.some(prefix => path.startsWith(prefix + '/'))) && !isAbsolute(path)
      && !path.includes('\\') && !path.includes(':')
      && path.split('/').every(part => part && part !== '.' && part !== '..'), 'activation_path_outside_evidence_scope');
    return resolve(root, path);
  }
  async function physicalPath(path) {
    const actual = await realpath(pathInScope(path));
    const prefix = allowedFiles.includes(path) ? dirname(path) : allowedRoots.find(prefix => path.startsWith(prefix + '/'));
    const selectedRoot = prefix === allowedRoots[0] ? evidenceRoot : await realpath(resolve(root, prefix));
    const rootInside = relative(root, selectedRoot);
    assert.ok(rootInside && !isAbsolute(rootInside) && rootInside !== '..'
      && !rootInside.startsWith('..' + sep)
      && relative(resolve(root, prefix), selectedRoot) === '', 'activation_evidence_root_symlink_escape');
    const inside = relative(selectedRoot, actual);
    assert.ok(inside && !isAbsolute(inside) && inside !== '..' && !inside.startsWith('..' + sep), 'activation_evidence_symlink_escape');
    return actual;
  }
  async function boundedRead(path, maximum) {
    assert.ok((await lstat(pathInScope(path))).isFile(), 'activation_parts_regular_file_required');
    const actual = await physicalPath(path);
    const file = await open(actual, 'r');
    try {
      const stat = await file.stat();
      assert.ok(stat.isFile() && stat.size > 0 && stat.size <= maximum, 'activation_parts_file_size');
      // One extra byte also detects growth after stat without an unbounded read.
      const buffer = Buffer.alloc(maximum + 1);
      let offset = 0;
      while (offset < buffer.length) {
        const { bytesRead } = await file.read(buffer, offset, buffer.length - offset, null);
        if (!bytesRead) break;
        offset += bytesRead;
      }
      assert.equal(offset, stat.size, 'activation_parts_file_changed');
      return buffer.subarray(0, offset);
    } finally { await file.close(); }
  }
  function exactKeys(value, names) {
    assert.ok(value && typeof value === 'object' && !Array.isArray(value), 'activation_parts_object');
    assert.deepEqual(Object.keys(value).sort(), [...names].sort(), 'activation_parts_fields');
  }
  return async path => {
    const resolved = pathInScope(path);
    let exists;
    try { exists = await lstat(resolved); }
    catch (error) { if (error.code !== 'ENOENT') throw error; }
    // Preserve the original-file path, including its existing outer hash checks.
    // A dangling link is not an absent original and may not trigger the fallback.
    if (exists) return readFile(await physicalPath(path));
    if (COMPRESSED_PROOFS.has(path)) {
      const compressed = await boundedRead(path + '.gz', FILE_GATE_BYTES);
      const bytes = gunzipSync(compressed, { maxOutputLength: 8 * 1024 * 1024 });
      assert.equal(sha256(bytes), COMPRESSED_PROOFS.get(path), 'activation_compressed_hash');
      return bytes;
    }
    const name = basename(path);
    if (!SPLIT_EVIDENCE_FILE.test(name)) return readFile(await physicalPath(path));
    const metadata = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(
      await boundedRead(path + '.parts.json', PARTS_MANIFEST_BYTES)));
    exactKeys(metadata, ['schema', 'bytes', 'sha256', 'parts']);
    assert.equal(metadata.schema, 'otziv-raw-evidence-parts-v1', 'activation_parts_schema');
    assert.ok(Number.isSafeInteger(metadata.bytes) && metadata.bytes > FILE_GATE_BYTES
      && metadata.bytes <= 2 * PART_BYTES, 'activation_parts_total_size');
    assert.match(metadata.sha256 || '', /^[a-f0-9]{64}$/, 'activation_parts_digest');
    assert.ok(Array.isArray(metadata.parts) && metadata.parts.length === 2, 'activation_parts_count');
    const expectedNames = [name + '.part001', name + '.part002'];
    for (const [index, part] of metadata.parts.entries()) {
      exactKeys(part, ['file', 'bytes', 'sha256']);
      assert.equal(part.file, expectedNames[index], 'activation_parts_filename_or_order');
      assert.ok(Number.isSafeInteger(part.bytes) && part.bytes > 0 && part.bytes <= PART_BYTES, 'activation_parts_chunk_size');
      assert.match(part.sha256 || '', /^[a-f0-9]{64}$/, 'activation_parts_chunk_digest');
    }
    assert.equal(metadata.parts.reduce((sum, part) => sum + part.bytes, 0), metadata.bytes, 'activation_parts_size_sum');
    const directory = dirname(await physicalPath(path + '.parts.json'));
    const found = (await readdir(directory)).filter(file => file.startsWith(name + '.part')).sort();
    assert.deepEqual(found, [...expectedNames, name + '.parts.json'].sort(), 'activation_parts_extra_or_missing_file');
    const buffers = [];
    for (const part of metadata.parts) {
      const bytes = await boundedRead(dirname(path).replaceAll('\\', '/') + '/' + part.file, part.bytes);
      assert.equal(bytes.length, part.bytes, 'activation_parts_chunk_bytes');
      assert.equal(sha256(bytes), part.sha256, 'activation_parts_chunk_hash');
      new TextDecoder('utf-8', { fatal: true }).decode(bytes);
      buffers.push(bytes);
    }
    const bytes = Buffer.concat(buffers, metadata.bytes);
    assert.equal(bytes.length, metadata.bytes, 'activation_parts_total_bytes');
    assert.equal(sha256(bytes), metadata.sha256, 'activation_parts_hash');
    return bytes;
  };
}

export async function validateRepositoryDefaults(root = process.cwd(), rows) {
  const read = await createEvidenceReader(root);
  const manifest = await read(MANIFEST);
  assert.equal(sha256(manifest), MANIFEST_SHA256, 'reviewed_frozen_manifest_changed');
  let activations;
  try { activations = JSON.parse(await read(ACTIVATIONS)); }
  catch (error) { if (error.code !== 'ENOENT') throw error; }
  return validateReviewedDefaults(rows || await repositoryInventory(root), manifest, activations, read, true);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const checks = await validateRepositoryDefaults(process.argv[2] || process.cwd());
  console.log(JSON.stringify({ result: 'PASS', reviewedReferences: checks.length,
    databaseDefaults: checks.some(check => check.databaseTransition) ? 'COORDINATED_CANDIDATE_REQUIRES_EXPLICIT_CUTOVER' : 'ORIGINAL_SOURCE_HOLD', networkCalls: 0 }));
}
