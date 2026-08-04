package com.hunt.otziv.common_billing.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CommonBillingReconciliationFailureStore {

    private static final String RESOURCE_TYPE = "duplicate_account";
    private static final int MAX_FAILURES = 5;

    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean shouldAttemptDuplicateAccount(Long accountId) {
        if (accountId == null || accountId <= 0) {
            return false;
        }
        List<Integer> blocked = jdbc.query("""
                SELECT 1
                FROM common_billing_reconciliation_failures
                WHERE resource_type = :resourceType
                  AND resource_id = :resourceId
                  AND retry_after > CURRENT_TIMESTAMP(6)
                LIMIT 1
                """, params(accountId), (rs, rowNum) -> 1);
        return blocked.isEmpty();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDuplicateAccountFailure(Long accountId, String failureCode) {
        recordDuplicateAccountFailure(accountId, failureCode, true);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDuplicateAccountFailure(
            Long accountId,
            String failureCode,
            boolean quarantinable
    ) {
        if (accountId == null || accountId <= 0) {
            return;
        }
        jdbc.update("""
                INSERT INTO common_billing_reconciliation_failures (
                    resource_type, resource_id, failure_count, last_error_code,
                    first_failed_at, last_failed_at, retry_after, quarantined_at
                ) VALUES (
                    :resourceType, :resourceId, 1, :failureCode,
                    CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6),
                    TIMESTAMPADD(MINUTE, 1, CURRENT_TIMESTAMP(6)), NULL
                )
                ON DUPLICATE KEY UPDATE
                    last_error_code = VALUES(last_error_code),
                    last_failed_at = CURRENT_TIMESTAMP(6),
                    retry_after = CASE
                        WHEN :quarantinable = 1 AND failure_count >= :maxFailuresMinusOne
                        THEN TIMESTAMPADD(HOUR, 24, CURRENT_TIMESTAMP(6))
                        ELSE TIMESTAMPADD(
                            MINUTE,
                            LEAST(60, POW(2, LEAST(failure_count, 10))),
                            CURRENT_TIMESTAMP(6)
                        )
                    END,
                    quarantined_at = CASE
                        WHEN :quarantinable = 1 AND failure_count >= :maxFailuresMinusOne
                        THEN COALESCE(quarantined_at, CURRENT_TIMESTAMP(6))
                        ELSE NULL
                    END,
                    failure_count = failure_count + 1
                """, params(accountId)
                .addValue("failureCode", safeFailureCode(failureCode))
                .addValue("quarantinable", quarantinable ? 1 : 0)
                .addValue("maxFailuresMinusOne", MAX_FAILURES - 1));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public long countQuarantinedDuplicateAccounts() {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM common_billing_reconciliation_failures
                WHERE resource_type = :resourceType
                  AND quarantined_at IS NOT NULL
                  AND retry_after > CURRENT_TIMESTAMP(6)
                """, new MapSqlParameterSource("resourceType", RESOURCE_TYPE), Long.class);
        return count == null ? 0L : Math.max(0L, count);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clearDuplicateAccountFailure(Long accountId) {
        if (accountId == null || accountId <= 0) {
            return;
        }
        jdbc.update("""
                DELETE FROM common_billing_reconciliation_failures
                WHERE resource_type = :resourceType
                  AND resource_id = :resourceId
                """, params(accountId));
    }

    private MapSqlParameterSource params(Long accountId) {
        return new MapSqlParameterSource()
                .addValue("resourceType", RESOURCE_TYPE)
                .addValue("resourceId", accountId);
    }

    private String safeFailureCode(String value) {
        String normalized = value == null ? "RuntimeException" : value.trim();
        if (!normalized.matches("[A-Za-z0-9_.-]{1,64}")) {
            return "RuntimeException";
        }
        return normalized;
    }
}
