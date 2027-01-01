-- One release per status episode. Reassignment or a new status invalidates the plan.
-- Keep order_changed, the audit trail and the optimistic version untouched.
CREATE TABLE staff_order_releases (
    order_id BIGINT NOT NULL PRIMARY KEY,
    worker_id BIGINT NOT NULL,
    status_id BIGINT NOT NULL,
    entered_at DATETIME(6) NOT NULL,
    available_from DATE NOT NULL,
    CONSTRAINT fk_staff_release_order FOREIGN KEY (order_id) REFERENCES orders(order_id) ON DELETE CASCADE,
    INDEX ix_staff_release_date (available_from, worker_id)
);
