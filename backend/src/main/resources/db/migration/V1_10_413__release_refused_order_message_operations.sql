-- An invoice or a review-check link keeps one operation id until its receipt (order_client_message_occurrences).
-- From this release a settled WhatsApp refusal (ACK -1) releases that id, so the next attempt is a new send to the
-- company's current group (ScheduledClientMessageService.finalizeScheduledDelivery). A refusal recorded before the
-- release kept the old id: the next attempt would replay the refusal to the old group once more and wait another day.
-- The group hold is the recorded proof of such a refusal: whatsapp_group_delivery_blocks.operation_id is written only
-- for a settled refusal. Unconfirmed occurrences holding a held operation get a new id now, the same rule as the code.
-- On 01.12.2026 this is order 28966 (review-check link, refused in the group that now belongs to other companies).
-- Nothing else changes: no task, order, envelope or hold row; a confirmed occurrence is never touched.
-- Rows are matched by operation id only (unique, ascii_bin in both tables): the text columns of these tables use
-- different collations on production, and comparing them fails.
START TRANSACTION;

CREATE TEMPORARY TABLE refused_order_message_release (
    refused_operation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    new_operation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    order_id BIGINT NOT NULL,
    PRIMARY KEY (refused_operation_id)
) ENGINE=InnoDB;

INSERT INTO refused_order_message_release (refused_operation_id, new_operation_id, order_id)
SELECT occurrence.operation_id, UUID(), occurrence.order_id
FROM order_client_message_occurrences occurrence
WHERE occurrence.confirmed = FALSE
  AND EXISTS (
      SELECT 1 FROM whatsapp_group_delivery_blocks hold
      WHERE hold.operation_id = occurrence.operation_id
  )
FOR UPDATE;

INSERT INTO business_audit_events
    (created_at, actor, source, action, entity_type, entity_id, order_id, old_value, new_value, details)
SELECT CURRENT_TIMESTAMP(6), 'system', 'migration:1.10.413', 'refused_order_message_released',
       'order', CAST(released.order_id AS CHAR), released.order_id,
       released.refused_operation_id, released.new_operation_id,
       CONCAT('WhatsApp refused ', occurrence.logical_kind, ' (group hold since ',
              (SELECT DATE_FORMAT(MIN(hold.rejected_at), '%Y-%m-%d %H:%i:%s') FROM whatsapp_group_delivery_blocks hold
               WHERE hold.operation_id = released.refused_operation_id),
              '); the next attempt sends anew to the company''s current group')
FROM refused_order_message_release released
JOIN order_client_message_occurrences occurrence ON occurrence.operation_id = released.refused_operation_id;

UPDATE order_client_message_occurrences occurrence
JOIN refused_order_message_release released ON released.refused_operation_id = occurrence.operation_id
SET occurrence.operation_id = released.new_operation_id,
    occurrence.generation = occurrence.generation + 1
WHERE occurrence.confirmed = FALSE;

DROP TEMPORARY TABLE refused_order_message_release;

COMMIT;
