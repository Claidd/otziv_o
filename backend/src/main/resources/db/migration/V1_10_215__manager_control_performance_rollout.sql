-- Performance features are dark-launched. They are enabled independently
-- after canary verification so the legacy synchronous endpoints remain an
-- immediate rollback path.
CREATE TABLE IF NOT EXISTS manager_control_read_models (
    manager_id BIGINT NOT NULL,
    control_date DATE NOT NULL,
    -- Monotonic source revision. Mutations increment it in their own
    -- transaction; delayed snapshot writers may only publish the revision
    -- captured before calculation. Retention tombstones payloads and advances
    -- this value instead of deleting the row, which prevents ABA resurrection.
    source_revision BIGINT NOT NULL DEFAULT 0,
    schema_version SMALLINT UNSIGNED NOT NULL DEFAULT 1,
    payload JSON NOT NULL,
    generated_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (manager_id, control_date),
    INDEX idx_manager_control_read_models_freshness
        (control_date, generated_at, manager_id),
    CONSTRAINT fk_manager_control_read_models_manager
        FOREIGN KEY (manager_id) REFERENCES managers (manager_id)
        ON DELETE CASCADE
) ENGINE=InnoDB;

-- MySQL DDL auto-commits, so keep a repaired/retried migration safe if an
-- earlier attempt created the table before source_revision was introduced.
SET @column_exists = (
    SELECT COUNT(1)
    FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'manager_control_read_models'
      AND COLUMN_NAME = 'source_revision'
);
SET @sql = IF(@column_exists = 0,
    'ALTER TABLE manager_control_read_models ADD COLUMN source_revision BIGINT NOT NULL DEFAULT 0 AFTER control_date',
    'SELECT ''manager_control_read_models.source_revision exists'''
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- Generic command_idempotency indexes lead with the resource boundary used
-- by this queue. Keep each DDL restart-safe because MySQL auto-commits ALTER
-- TABLE and a failed migration can otherwise leave only the first index.
SET @index_exists = (
    SELECT COUNT(1)
    FROM INFORMATION_SCHEMA.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'command_idempotency'
      AND INDEX_NAME = 'idx_command_idempotency_resource_external'
);
SET @sql = IF(@index_exists = 0,
    'ALTER TABLE command_idempotency ADD INDEX idx_command_idempotency_resource_external (resource_type, external_reference)',
    'SELECT ''idx_command_idempotency_resource_external exists'''
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @index_exists = (
    SELECT COUNT(1)
    FROM INFORMATION_SCHEMA.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'command_idempotency'
      AND INDEX_NAME = 'idx_command_idempotency_resource_recovery'
);
SET @sql = IF(@index_exists = 0,
    'ALTER TABLE command_idempotency ADD INDEX idx_command_idempotency_resource_recovery (resource_type, status, processing_lease_until, created_at, command_idempotency_id)',
    'SELECT ''idx_command_idempotency_resource_recovery exists'''
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

INSERT IGNORE INTO app_settings (setting_key, setting_value, updated_at) VALUES
    ('manager-control.summary-cache.enabled', 'false', CURRENT_TIMESTAMP),
    ('manager-control.summary-cache.ttl-ms', '10000', CURRENT_TIMESTAMP),
    ('manager-control.read-model.enabled', 'false', CURRENT_TIMESTAMP),
    ('manager-control.read-model.max-age-seconds', '900', CURRENT_TIMESTAMP),
    ('manager-control.async-refresh.enabled', 'false', CURRENT_TIMESTAMP);
