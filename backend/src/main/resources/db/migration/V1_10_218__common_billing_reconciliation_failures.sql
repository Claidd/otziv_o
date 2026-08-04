CREATE TABLE IF NOT EXISTS common_billing_reconciliation_failures (
    resource_type VARCHAR(48) NOT NULL,
    resource_id BIGINT NOT NULL,
    failure_count INT UNSIGNED NOT NULL DEFAULT 0,
    last_error_code VARCHAR(64) NOT NULL,
    first_failed_at DATETIME(6) NOT NULL,
    last_failed_at DATETIME(6) NOT NULL,
    retry_after DATETIME(6) NOT NULL,
    quarantined_at DATETIME(6) NULL,
    PRIMARY KEY (resource_type, resource_id),
    INDEX idx_common_billing_reconciliation_retry
        (resource_type, quarantined_at, retry_after, resource_id)
) ENGINE=InnoDB;
