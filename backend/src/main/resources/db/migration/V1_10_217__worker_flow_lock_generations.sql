CREATE TABLE IF NOT EXISTS worker_flow_lock_orders (
    lock_key VARCHAR(150) NOT NULL,
    order_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (lock_key, order_id),
    INDEX idx_worker_flow_lock_orders_order (order_id, lock_key),
    CONSTRAINT fk_worker_flow_lock_orders_lock
        FOREIGN KEY (lock_key) REFERENCES worker_flow_locks (lock_key)
        ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB;
