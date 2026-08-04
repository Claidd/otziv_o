-- Supports the bounded missing-first / oldest-first current-day projector.
-- Keep the migration restart-safe because MySQL auto-commits ALTER TABLE.
SET @index_exists = (
    SELECT COUNT(1)
    FROM INFORMATION_SCHEMA.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'worker_daily_performance'
      AND INDEX_NAME = 'idx_worker_daily_performance_projection'
);
SET @sql = IF(
    @index_exists = 0,
    'ALTER TABLE worker_daily_performance ADD INDEX idx_worker_daily_performance_projection (progress_date, updated_at, worker_id)',
    'SELECT ''idx_worker_daily_performance_projection exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
