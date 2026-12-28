import {currentSummary as effectiveC72Summary} from './postgres-c72-scope.mjs';
import {effectiveC71Summary} from './postgres-c71-adjudication.mjs';
import assert from 'node:assert/strict';
import { effectiveScanSummary } from './grafana-tempo-adjudication.mjs';
import { effectiveAlloySummary } from './alloy-daemon-adjudication.mjs';
import { effectivePostgresSummary } from './ssl-refresh.mjs';
import { effectiveGosuSummary } from './postgres-gosu-adjudication.mjs';
import { effectivePostgresC36Summary } from './postgres-c36-adjudication.mjs';
import { effectiveC58Summary } from './postgres-c58-adjudication.mjs';
import { effectiveC64Summary } from './postgres-c64-quic-extension.mjs';
import { effectiveC69Summary } from './postgres-review-renewal.mjs';
import { effectiveC54Summary } from './postgres-c54-adjudication.mjs';
import { effectivePostgresC51Summary } from './postgres-c51-adjudication.mjs';
import { effectiveRiskAcceptanceSummary, OPENFGA_ACCEPTED_STATUS } from './grafana-openfga-acceptance.mjs';
import { effectiveOwnerAcceptanceSummary, OWNER_ACCEPTED_STATUS } from './owner-risk-acceptances.mjs';

// Accept the raw counter summary, never an earlier verdict or pre-subtracted counters.
// Inspection failures and finding counts are separate inputs to the final verdict.
export function combinedScanSummary(summary, { grafana = null, alloy = null, postgres = null, gosu = null, openfga = null,
  owner = null } = {}) {
  assert.ok(!Object.hasOwn(summary, 'result') &&
    !Object.keys(summary).some(key => key.startsWith('effective') || key.startsWith('adjudicated')),
  'scan_verdict_requires_raw_summary');
  for (const key of ['high', 'critical', 'blockingFixedHighOrCritical', 'unfixedHighOrCritical'])
    assert.ok(Number.isSafeInteger(summary[key]) && summary[key] >= 0, 'scan_verdict_invalid_counts');
  assert.equal(summary.high + summary.critical,
    summary.blockingFixedHighOrCritical + summary.unfixedHighOrCritical, 'scan_verdict_invalid_counts');

  const positions = new Set();
  for (const [proof, acceptedStatus] of [[grafana, 'EXACT_BINARY_FIXED_CODE_PROVEN'],
    [alloy, 'EXACT_BINARY_AFFECTED_CODE_ABSENT'], [postgres, 'EXACT_RUNTIME_VERIFIED'],
    [gosu, 'EXACT_BINARY_AFFECTED_CODE_ABSENT'], [openfga, OPENFGA_ACCEPTED_STATUS], [owner, OWNER_ACCEPTED_STATUS]]) {
    if (!proof) continue;
    assert.ok(['NOT_APPLICABLE', 'REJECTED', acceptedStatus].includes(proof.status), 'scan_verdict_unknown_status');
    assert.ok(Array.isArray(proof.decisions), 'scan_verdict_invalid_decisions');
    if (proof.status !== acceptedStatus) assert.equal(proof.decisions.length, 0, 'scan_verdict_unverified_decisions');
    for (const decision of proof.decisions) {
      assert.ok(Number.isSafeInteger(decision.resultIndex) && decision.resultIndex >= 0 &&
        Number.isSafeInteger(decision.findingIndex) && decision.findingIndex >= 0 &&
        !(decision.fixedHighOrCritical && decision.unfixedHighOrCritical), 'scan_verdict_invalid_decisions');
      const position = `${decision.resultIndex}:${decision.findingIndex}`;
      assert.ok(!positions.has(position), 'scan_verdict_overlapping_decisions');
      positions.add(position);
    }
  }
  const rejected = [grafana, alloy, postgres, gosu, openfga, owner].some(proof => proof?.status === 'REJECTED');
  const legacy = effectiveAlloySummary(effectiveScanSummary(summary, grafana), alloy);
  if (!postgres || postgres.status === 'NOT_APPLICABLE') {
    // The owner's time-limited acceptances apply last, to the findings no reviewed proof accounted for.
    const accepted = effectiveOwnerAcceptanceSummary(effectiveRiskAcceptanceSummary(legacy, openfga), owner);
    return rejected ? { ...accepted, result: 'FAIL' } : accepted;
  }
  assert.notEqual(openfga?.status, OPENFGA_ACCEPTED_STATUS, 'scan_verdict_openfga_acceptance_outside_grafana');
  assert.notEqual(owner?.status, OWNER_ACCEPTED_STATUS, 'scan_verdict_owner_acceptance_outside_scope');

  // The intermediate verdict above is derived only from remaining fixed findings.
  // PostgreSQL can account for those findings after exact runtime verification.
  // Carry counters forward and recompute severity; preserve every inspection failure.
  const { result: intermediateSeverityVerdict, ...counters } = legacy;
  if (postgres.schema === 'otziv-postgres-c36-adjudication-v1') {
    assert.equal(gosu, null, 'scan_verdict_c36_separate_gosu_forbidden');
    const reviewed = effectivePostgresC36Summary(counters, postgres);
    return rejected ? { ...reviewed, result: 'FAIL' } : reviewed;
  }
  if (postgres.schema === 'otziv-postgres-c58-adjudication-v1') {
    assert.equal(gosu, null, 'postgres_c58_duplicate_gosu_review');
    const reviewed = effectiveC58Summary(counters, postgres);
    return rejected ? { ...reviewed, result: 'FAIL' } : reviewed;
  }
  if (postgres.schema === 'otziv-postgres-c72-adjudication-v1') {
    assert.equal(gosu, null, 'postgres_c72_duplicate_gosu_review');
    const reviewed = effectiveC72Summary(counters, postgres);
    return rejected ? { ...reviewed, result: 'FAIL' } : reviewed;
  }
  if (postgres.schema === 'otziv-postgres-c71-adjudication-v1') {
    assert.equal(gosu, null, 'postgres_c71_duplicate_gosu_review');
    const reviewed = effectiveC71Summary(counters, postgres);
    return rejected ? { ...reviewed, result: 'FAIL' } : reviewed;
  }
  if (postgres.schema === 'otziv-postgres-c69-adjudication-v1') {
    assert.equal(gosu, null, 'postgres_c69_duplicate_gosu_review');
    const reviewed = effectiveC69Summary(counters, postgres);
    return rejected ? { ...reviewed, result: 'FAIL' } : reviewed;
  }
  if (postgres.schema === 'otziv-postgres-c64-adjudication-v1') {
    assert.equal(gosu, null, 'postgres_c64_duplicate_gosu_review');
    const reviewed = effectiveC64Summary(counters, postgres);
    return rejected ? { ...reviewed, result: 'FAIL' } : reviewed;
  }
  if (postgres.schema === 'otziv-postgres-c54-adjudication-v1') {
    assert.equal(gosu, null, 'postgres_c54_duplicate_gosu_review');
    const reviewed = effectiveC54Summary(counters, postgres);
    return rejected ? { ...reviewed, result: 'FAIL' } : reviewed;
  }
  if (postgres.schema === 'otziv-postgres-c51-adjudication-v1') {
    assert.equal(gosu, null, 'scan_verdict_c51_separate_gosu_forbidden');
    const reviewed = effectivePostgresC51Summary(counters, postgres);
    return rejected ? { ...reviewed, result: 'FAIL' } : reviewed;
  }
  const reviewed = effectiveGosuSummary(effectivePostgresSummary(counters, postgres), gosu);
  return rejected ? { ...reviewed, result: 'FAIL' } : reviewed;
}
