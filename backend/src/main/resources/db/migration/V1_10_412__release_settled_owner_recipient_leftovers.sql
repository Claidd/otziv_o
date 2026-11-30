-- Owner decision of 01.12.2026: orders 26061 and 25326 were each paid exactly once; nobody paid twice. The September
-- bank statements are no longer available, so the decision rests on the owner's own word.
--
-- Link 7410 (order 26061, 600 RUB) is a cancelled card-transfer instruction. A manager reported «Фирма владельца»
-- on it (owner request 2), the link was replaced by 7438, and the owner confirmed the 600 RUB on 7438 on 02.09
-- (attribution 225). Link 7619 (order 25326, 1000 RUB) was paid by the bank through SBP 49 s after a manager
-- reported «По реквизитам» (owner request 10). Both requests are SUPERSEDED, and both links kept their frozen
-- recipient mark without an attribution, which keeps the orders out of the nightly archive for good.
--
-- Clear exactly these two marks, only while each link is still in the verified state, with a full snapshot of the
-- cleared fields in business_audit_events. No money, allocation, attribution, request or report row changes; an
-- attribution must not be written instead (600 RUB would count twice, and 7619 is a bank payment).
START TRANSACTION;

-- The application's lock order: the order, then its payment links.
SELECT order_id INTO @owner_leftover_lock_25326 FROM orders WHERE order_id = 25326 FOR UPDATE;
SELECT order_id INTO @owner_leftover_lock_26061 FROM orders WHERE order_id = 26061 FOR UPDATE;
SELECT COUNT(*) INTO @owner_leftover_link_locks
FROM payment_links WHERE order_id IN (25326, 26061) FOR UPDATE;

CREATE TEMPORARY TABLE owner_recipient_leftover (
    link_id BIGINT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    approval_id BIGINT NOT NULL,
    basis VARCHAR(500) NOT NULL
);

-- 7410: cancelled without any payment; the order was paid once by 7438, attributed to the owner.
INSERT INTO owner_recipient_leftover (link_id, order_id, approval_id, basis)
SELECT pl.id, pl.order_id, approval.id,
       'Owner decision 01.12.2026: order paid once (by link 7438, attribution to the owner); link 7410 was cancelled without payment'
FROM payment_links pl
JOIN orders o ON o.order_id = pl.order_id
JOIN order_statuses s ON s.order_status_id = o.order_status
JOIN owner_manual_card_payment_approvals approval
  ON approval.payment_link_id = pl.id AND approval.order_id = pl.order_id
WHERE pl.id = 7410 AND pl.order_id = 26061 AND approval.id = 2
  AND s.order_status_title = 'Оплачено'
  AND approval.status = 'SUPERSEDED'
  AND pl.status = 'CANCELED' AND pl.payment_method = 'MANUAL_MOBILE_BANK'
  AND pl.paid_at IS NULL AND pl.confirmed_amount_kopecks IS NULL
  AND pl.manual_reported_at IS NULL AND pl.manual_confirmed_at IS NULL
  AND pl.contractor_evidence_original_link_id IS NULL
  AND pl.manual_actual_recipient_frozen_at IS NOT NULL
  AND pl.manual_actual_recipient_type = 'OWNER' AND pl.manual_actual_recipient_profile_id IS NULL
  AND pl.manual_actual_task_id IS NULL
  AND NOT EXISTS (SELECT 1 FROM payment_links evidence WHERE evidence.contractor_evidence_original_link_id = pl.id)
  AND NOT EXISTS (SELECT 1 FROM contractor_actual_payment_attributions attribution
                  WHERE attribution.source_kind = 'PAYMENT_LINK'
                    AND (attribution.source_id = pl.id OR attribution.evidence_id = pl.id))
  AND EXISTS (SELECT 1 FROM payment_links replacement
              JOIN contractor_actual_payment_attributions paid
                ON paid.source_kind = 'PAYMENT_LINK' AND paid.source_id = replacement.id
              WHERE replacement.id = 7438 AND replacement.order_id = pl.order_id
                AND replacement.status = 'CONFIRMED'
                AND paid.actual_recipient_type = 'OWNER' AND paid.actual_recipient_profile_id IS NULL
                AND paid.amount_kopecks >= pl.amount_kopecks);

-- 7619: paid by the bank on the very same link to its route recipient, the owner.
INSERT INTO owner_recipient_leftover (link_id, order_id, approval_id, basis)
SELECT pl.id, pl.order_id, approval.id,
       'Owner decision 01.12.2026: order paid once (by the bank through SBP on link 7619 to the owner); the manager report was not a second payment'
FROM payment_links pl
JOIN orders o ON o.order_id = pl.order_id
JOIN order_statuses s ON s.order_status_id = o.order_status
JOIN owner_manual_card_payment_approvals approval
  ON approval.payment_link_id = pl.id AND approval.order_id = pl.order_id
WHERE pl.id = 7619 AND pl.order_id = 25326 AND approval.id = 10
  AND s.order_status_title = 'Оплачено'
  AND approval.status = 'SUPERSEDED'
  AND pl.status = 'CONFIRMED' AND pl.payment_method = 'SBP_QR'
  AND pl.paid_at IS NOT NULL AND pl.manual_confirmed_at IS NULL
  AND NULLIF(TRIM(pl.tbank_payment_id), '') IS NOT NULL
  AND pl.confirmed_amount_kopecks = pl.amount_kopecks
  AND pl.contractor_evidence_original_link_id IS NULL
  AND pl.manual_actual_recipient_frozen_at IS NOT NULL
  AND pl.manual_actual_recipient_type = 'OWNER' AND pl.manual_actual_recipient_profile_id IS NULL
  AND pl.manual_actual_task_id IS NULL
  AND NOT EXISTS (SELECT 1 FROM payment_links evidence WHERE evidence.contractor_evidence_original_link_id = pl.id)
  AND NOT EXISTS (SELECT 1 FROM contractor_actual_payment_attributions attribution
                  WHERE attribution.source_kind = 'PAYMENT_LINK'
                    AND (attribution.source_id = pl.id OR attribution.evidence_id = pl.id))
  AND EXISTS (SELECT 1 FROM contractor_payment_allocations route
              WHERE route.source_type = 'PAYMENT_LINK' AND route.source_id = pl.id
                AND route.mode = 'LIVE' AND route.status = 'CONFIRMED'
                AND route.recipient_type = 'OWNER' AND route.confirmed_kopecks = pl.amount_kopecks);

INSERT INTO business_audit_events
    (created_at, actor, source, action, entity_type, entity_id, order_id, old_value, new_value, details)
SELECT CURRENT_TIMESTAMP(6), 'system', 'migration:1.10.412', 'frozen_recipient_leftover_cleared',
       'payment_link', CAST(pl.id AS CHAR), pl.order_id,
       JSON_OBJECT(
           'manual_actual_accounting_mode', pl.manual_actual_accounting_mode,
           'manual_actual_original_cash_destination_kind', pl.manual_actual_original_cash_destination_kind,
           'manual_actual_original_allocation_id', pl.manual_actual_original_allocation_id,
           'manual_actual_client_facing_allocation_id', pl.manual_actual_client_facing_allocation_id,
           'manual_actual_original_recipient_type', pl.manual_actual_original_recipient_type,
           'manual_actual_original_recipient_profile_id', pl.manual_actual_original_recipient_profile_id,
           'manual_actual_original_recipient_user_id', pl.manual_actual_original_recipient_user_id,
           'manual_actual_original_recipient_name_snapshot', pl.manual_actual_original_recipient_name_snapshot,
           'manual_actual_original_task_id', pl.manual_actual_original_task_id,
           'manual_actual_original_task_generation', pl.manual_actual_original_task_generation,
           'manual_actual_original_task_target_kind', pl.manual_actual_original_task_target_kind,
           'manual_actual_cash_destination_kind', pl.manual_actual_cash_destination_kind,
           'manual_actual_recipient_type', pl.manual_actual_recipient_type,
           'manual_actual_recipient_profile_id', pl.manual_actual_recipient_profile_id,
           'manual_actual_recipient_user_id', pl.manual_actual_recipient_user_id,
           'manual_actual_recipient_name_snapshot', pl.manual_actual_recipient_name_snapshot,
           'manual_actual_task_id', pl.manual_actual_task_id,
           'manual_actual_task_generation', pl.manual_actual_task_generation,
           'manual_actual_task_target_kind', pl.manual_actual_task_target_kind,
           'manual_actual_current_worker_id', pl.manual_actual_current_worker_id,
           'manual_actual_current_manager_id', pl.manual_actual_current_manager_id,
           'manual_actual_reason', pl.manual_actual_reason,
           'manual_actual_receipt_url', pl.manual_actual_receipt_url,
           'manual_actual_actor', pl.manual_actual_actor,
           'manual_actual_recipient_frozen_at', CAST(pl.manual_actual_recipient_frozen_at AS CHAR)
       ),
       'frozen recipient cleared; no attribution written',
       CONCAT(fix.basis, '; owner request ', fix.approval_id, ' SUPERSEDED; September statements unavailable')
FROM payment_links pl
JOIN owner_recipient_leftover fix ON fix.link_id = pl.id;

UPDATE payment_links pl
JOIN owner_recipient_leftover fix ON fix.link_id = pl.id
SET pl.manual_actual_accounting_mode = NULL,
    pl.manual_actual_original_cash_destination_kind = NULL,
    pl.manual_actual_original_task_id = NULL,
    pl.manual_actual_original_task_generation = NULL,
    pl.manual_actual_original_task_target_kind = NULL,
    pl.manual_actual_original_allocation_id = NULL,
    pl.manual_actual_client_facing_allocation_id = NULL,
    pl.manual_actual_original_recipient_type = NULL,
    pl.manual_actual_original_recipient_profile_id = NULL,
    pl.manual_actual_original_recipient_user_id = NULL,
    pl.manual_actual_original_recipient_name_snapshot = NULL,
    pl.manual_actual_cash_destination_kind = NULL,
    pl.manual_actual_task_id = NULL,
    pl.manual_actual_task_generation = NULL,
    pl.manual_actual_task_target_kind = NULL,
    pl.manual_actual_recipient_type = NULL,
    pl.manual_actual_recipient_profile_id = NULL,
    pl.manual_actual_recipient_user_id = NULL,
    pl.manual_actual_recipient_name_snapshot = NULL,
    pl.manual_actual_current_worker_id = NULL,
    pl.manual_actual_current_manager_id = NULL,
    pl.manual_actual_reason = NULL,
    pl.manual_actual_receipt_url = NULL,
    pl.manual_actual_actor = NULL,
    pl.manual_actual_recipient_frozen_at = NULL,
    pl.row_version = pl.row_version + 1,
    pl.updated_at = CURRENT_TIMESTAMP(6);

DROP TEMPORARY TABLE owner_recipient_leftover;
COMMIT;
