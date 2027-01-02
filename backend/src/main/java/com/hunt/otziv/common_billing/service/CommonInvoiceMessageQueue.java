package com.hunt.otziv.common_billing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hunt.otziv.client_messages.api.DeliveryOperation;
import com.hunt.otziv.common.StaffCalendar;
import com.hunt.otziv.security.credentials.CredentialCipher;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Billing owns its frozen commands. Claims are short; UNKNOWN is receipt-only. */
@Service
@RequiredArgsConstructor
public class CommonInvoiceMessageQueue implements com.hunt.otziv.client_messages.api.DeliveryQueueHealth,
        com.hunt.otziv.common_billing.api.CommonInvoiceDeliveryWait {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CredentialCipher cipher;

    @Override @Transactional(readOnly = true, timeout = 3)
    public Optional<Wait> autoresponderWait(String operationId) {
        if (operationId == null || operationId.isBlank()) return Optional.empty();
        return jdbc.query("""
                SELECT state,error_code,created_at,lease_until>CURRENT_TIMESTAMP(6) FROM common_invoice_message_queue
                WHERE operation_id=?
                """, (rs, row) -> {
            String state = rs.getString(1);
            String code = rs.getString(2) == null ? "" : rs.getString(2).trim();
            java.time.LocalDateTime queuedAt = rs.getTimestamp(3) == null ? null : rs.getTimestamp(3).toLocalDateTime();
            boolean leased = rs.getBoolean(4);
            // A held message is QUEUED/RETRYABLE between tries and briefly SENDING while the worker
            // re-checks the rules; a SENDING row past its lease or with another code is a send in doubt.
            boolean neverTried = "QUEUED".equals(state) && code.isEmpty();
            boolean held = AUTORESPONDER_HOLD_CODES.contains(code)
                    && ("QUEUED".equals(state) || "RETRYABLE".equals(state) || ("SENDING".equals(state) && leased));
            return neverTried || held ? new Wait(code, queuedAt) : null;
        }, operationId).stream().filter(Objects::nonNull).findFirst();
    }

    @Override public String queueName() { return "common_invoice"; }
    @Override @Transactional(readOnly = true, timeout = 3)
    public List<Row> deliveryQueueHealth() {
        // A planned wait uses the staff calendar. A gateway failure, disabled sender,
        // expired lease or missing receipt must still be visible during a holiday.
        Object[] holds = SCHEDULE_HOLD_CODES.toArray();
        String placeholders = String.join(",", java.util.Collections.nCopies(holds.length, "?"));
        String sql = """
                SELECT state, COUNT(*), CURRENT_TIMESTAMP(6),
                       MIN(scheduled_at), MIN(IF(scheduled_at IS NULL, created_at, NULL)),
                       SUM(IF(lease_until < CURRENT_TIMESTAMP(6), 1, 0))
                FROM (
                    SELECT state, created_at, lease_until,
                           CASE WHEN state IN ('QUEUED','RETRYABLE') AND error_code IN (%s) THEN next_attempt_at
                                WHEN state='QUEUED' AND attempts=0 AND error_code IS NULL
                                     AND dispatch_started_at IS NULL THEN created_at END AS scheduled_at
                    FROM common_invoice_message_queue
                    WHERE replacement_operation_id IS NULL
                      AND state IN ('QUEUED','SENDING','RETRYABLE','UNKNOWN','FAILED')
                ) delivery
                GROUP BY state
                """.formatted(placeholders); // sql-guard: allow -- placeholders for bound constant codes only
        return jdbc.query(sql, (rs, n) -> new Row(State.valueOf(rs.getString(1)), rs.getLong(2),
                oldestSeconds(rs.getObject(3, LocalDateTime.class), rs.getObject(4, LocalDateTime.class),
                        rs.getObject(5, LocalDateTime.class)), rs.getLong(6)), holds);
    }

    static long oldestSeconds(LocalDateTime now, LocalDateTime scheduled, LocalDateTime other) {
        long planned = scheduled == null ? 0 : StaffCalendar.elapsed(scheduled, now).toSeconds();
        long actual = other == null ? 0 : java.time.Duration.between(other, now).toSeconds();
        return Math.max(0, Math.max(planned, actual));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(PreparedCommonInvoiceMessage prepared) {
        if (prepared.alreadyConfirmed()) return;
        if (!cipher.isEnabled()) throw new IllegalStateException("Billing delivery snapshots require encryption");
        String plaintext;
        try { plaintext = json.writeValueAsString(prepared); }
        catch (Exception invalid) { throw new IllegalArgumentException("Invalid billing delivery snapshot", invalid); }
        jdbc.update("""
                INSERT INTO common_invoice_message_queue(operation_id, invoice_id, envelope_ciphertext)
                VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE operation_id=operation_id
                """, prepared.operationId(), prepared.invoiceId(), cipher.encrypt(plaintext));
        PreparedCommonInvoiceMessage stored = snapshot(prepared.operationId());
        if (!Objects.equals(stored, prepared)) throw new IllegalStateException("Billing operation already has a different envelope");
    }

    /** Only commands for which the worker can still prove no delivery took place may be replaced. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean supersedeUnsentRepricing(long invoiceId, String operationId) {
        return operationId.startsWith("bad-review-invoice:") && jdbc.update("""
                UPDATE common_invoice_message_queue SET state='SUPERSEDED',error_code='amount_changed'
                WHERE invoice_id=? AND operation_id=? AND state IN ('QUEUED','RETRYABLE') AND lease_until IS NULL
                """, invoiceId, operationId) == 1;
    }

    /**
     * A command that never reached the messenger and that no worker holds now: queued or held by the
     * autoresponder (business window, daily limit, interval, pause), with no dispatch start recorded.
     */
    boolean isWaitingUndispatched(long invoiceId, String operationId) {
        if (operationId == null || operationId.isBlank()) return false;
        Integer waiting = jdbc.queryForObject("""
                SELECT COUNT(*) FROM common_invoice_message_queue
                WHERE invoice_id=? AND operation_id=? AND replacement_operation_id IS NULL AND dispatch_started_at IS NULL
                  AND state IN ('QUEUED','RETRYABLE') AND lease_until IS NULL AND claim_token IS NULL
                """, Integer.class, invoiceId, operationId);
        return waiting != null && waiting == 1;
    }

    /**
     * Retires such a command under the invoice lock. The same conditions are rechecked in the update, so a
     * worker that claimed it in the meantime keeps it, and a later dispatch attempt of the retired claim fails.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean retireWaitingUndispatched(long invoiceId, String operationId, String reason) {
        return jdbc.update("""
                UPDATE common_invoice_message_queue SET state='SUPERSEDED',error_code=?,
                    reviewed_at=CURRENT_TIMESTAMP(6),reviewed_by='system:waiting-reminder-retired',updated_at=CURRENT_TIMESTAMP(6)
                WHERE invoice_id=? AND operation_id=? AND replacement_operation_id IS NULL AND dispatch_started_at IS NULL
                  AND state IN ('QUEUED','RETRYABLE') AND lease_until IS NULL AND claim_token IS NULL
                """, reason, invoiceId, operationId) == 1;
    }

    Optional<PreparedCommonInvoiceMessage> unresolved(long invoiceId) {
        return jdbc.query("SELECT operation_id FROM common_invoice_message_queue WHERE invoice_id=? AND replacement_operation_id IS NULL AND state NOT IN ('SENT','SUPERSEDED') ORDER BY created_at LIMIT 1",
                (rs, row) -> rs.getString(1), invoiceId).stream().findFirst().map(this::snapshot);
    }

    /** Must follow the invoice lock; a worker has to own a lease before freezing any provider call. */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean retireUnstarted(long invoiceId, String operationId,
            com.hunt.otziv.client_messages.api.ClientMessageDelivery delivery) {
        return retireUnstarted(invoiceId, operationId, delivery, false);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    boolean retireUnstarted(long invoiceId, String operationId,
            com.hunt.otziv.client_messages.api.ClientMessageDelivery delivery, boolean gatewayRejectionVerified) {
        var rows = jdbc.query("""
                SELECT state,error_code,dispatch_started_at,lease_until,claim_token,replacement_operation_id
                FROM common_invoice_message_queue WHERE invoice_id=? AND operation_id=? FOR UPDATE
                """, (rs,n) -> new UnstartedRow(rs.getString(1), rs.getString(2),
                        rs.getObject(3) != null, rs.getObject(4) != null, rs.getString(5), rs.getString(6)), invoiceId, operationId);
        if (rows.isEmpty()) return false;
        var row = rows.getFirst();
        boolean known = row.code() == null || row.code().isBlank() || "context_changed".equals(row.code())
                || com.hunt.otziv.client_messages.api.ClientMessageDelivery.isKnownUnsent(
                        com.hunt.otziv.client_messages.dto.ClientMessageSendResult.failed(row.code(), ""));
        if (!java.util.Set.of("FAILED", "QUEUED", "RETRYABLE").contains(row.state()) || !known
                || row.dispatched() || row.leased() || row.claim() != null || row.replacement() != null
                || !(delivery.hasNoRecordedOperation(operationId)
                    || (gatewayRejectionVerified && "FAILED".equals(row.state()) && "gateway_not_ready".equals(row.code())))) return false;
        return jdbc.update("""
                UPDATE common_invoice_message_queue SET state='SUPERSEDED',error_code='unstarted_context_replaced',
                reviewed_at=CURRENT_TIMESTAMP(6),reviewed_by='system:unstarted-invoice-recovery',updated_at=CURRENT_TIMESTAMP(6)
                WHERE invoice_id=? AND operation_id=?
                """, invoiceId, operationId) == 1;
    }

    private record UnstartedRow(String state, String code, boolean dispatched, boolean leased, String claim, String replacement) {}

    @Transactional(propagation = Propagation.MANDATORY)
    void linkRetiredReplacement(long invoiceId, String previous, String replacement) {
        int changed = jdbc.update("""
                UPDATE common_invoice_message_queue old_command
                JOIN common_invoice_message_queue new_command ON new_command.operation_id=? AND new_command.invoice_id=old_command.invoice_id
                SET old_command.replacement_operation_id=new_command.operation_id
                WHERE old_command.operation_id=? AND old_command.invoice_id=? AND old_command.state='SUPERSEDED'
                  AND old_command.error_code='unstarted_context_replaced' AND old_command.replacement_operation_id IS NULL
                """, replacement, previous, invoiceId);
        if (changed != 1) throw new IllegalStateException("Retired invoice command replacement was not linked");
    }

    PreparedCommonInvoiceMessage snapshot(String operationId) {
        var row = jdbc.queryForMap("SELECT invoice_id,envelope_ciphertext FROM common_invoice_message_queue WHERE operation_id=?", operationId);
        String encrypted = (String) row.get("envelope_ciphertext");
        if (encrypted == null || !encrypted.startsWith("enc:")) throw new IllegalStateException("Billing snapshot encryption is missing");
        try {
            var prepared = json.readValue(cipher.decrypt(encrypted), PreparedCommonInvoiceMessage.class);
            if (!operationId.equals(prepared.operationId()) || ((Number) row.get("invoice_id")).longValue() != prepared.invoiceId())
                throw new IllegalStateException("Billing snapshot identity mismatch");
            return prepared;
        } catch (Exception invalid) { throw new IllegalStateException("Billing snapshot is unreadable; dispatch blocked", invalid); }
    }

    public void markDispatchStarted(Claim claim) {
        int updated = jdbc.update("""
                UPDATE common_invoice_message_queue SET dispatch_started_at=CURRENT_TIMESTAMP(6)
                WHERE operation_id=? AND claim_token=? AND lease_until>CURRENT_TIMESTAMP(6)
                  AND replacement_operation_id IS NULL
                """, claim.operationId(), claim.token());
        if (updated != 1) throw new IllegalStateException("Billing dispatch claim has expired");
    }

    record ReviewRow(java.time.LocalDateTime prepared, java.time.LocalDateTime attempted, String replacement) {}

    ReviewRow reviewRow(long invoiceId, String operationId) {
        return jdbc.query("SELECT created_at,dispatch_started_at,replacement_operation_id FROM common_invoice_message_queue WHERE invoice_id=? AND operation_id=?",
                (rs, n) -> new ReviewRow(rs.getObject(1, java.time.LocalDateTime.class),
                        rs.getObject(2, java.time.LocalDateTime.class), rs.getString(3)), invoiceId, operationId).stream().findFirst().orElse(null);
    }

    // Keep the original outcome and receipt-only reconciliation. Only its newer, different amount can be issued.
    @Transactional(propagation = Propagation.MANDATORY)
    boolean recordStatementReview(long invoiceId, String operationId, String replacement, String actor) {
        return jdbc.update("""
                UPDATE common_invoice_message_queue SET reviewed_at=CURRENT_TIMESTAMP(6),reviewed_by=?,replacement_operation_id=?
                WHERE invoice_id=? AND operation_id=? AND replacement_operation_id IS NULL AND lease_until IS NULL
                AND (state='SENT' OR (state='UNKNOWN' AND error_code='whatsapp_history_checked_no_receipt'))
                """, actor, replacement, invoiceId, operationId) == 1;
    }

    public DeliveryOperation status(String operationId) {
        if (operationId == null) return null;
        return jdbc.query("SELECT state,attempts,error_code FROM common_invoice_message_queue WHERE operation_id=?",
                (rs, row) -> new DeliveryOperation(operationId, rs.getString(1), rs.getInt(2), rs.getString(3)), operationId)
                .stream().findFirst().orElse(null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Claim> claim() {
        List<Claim> rows = jdbc.query("""
                SELECT operation_id,invoice_id,state,attempts FROM common_invoice_message_queue
                WHERE state IN ('QUEUED','RETRYABLE','SENDING','UNKNOWN') AND next_attempt_at<=CURRENT_TIMESTAMP(6)
                  AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP(6))
                ORDER BY next_attempt_at,created_at LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new Claim(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getInt(4), UUID.randomUUID().toString()));
        if (rows.isEmpty()) return Optional.empty();
        Claim claim = rows.getFirst();
        jdbc.update("""
                UPDATE common_invoice_message_queue SET state='SENDING',claim_token=?,
                    attempts=attempts+?,lease_until=TIMESTAMPADD(MINUTE,5,CURRENT_TIMESTAMP(6)) WHERE operation_id=?
                """, claim.token(), claim.mayDispatch() ? 1 : 0, claim.operationId());
        return Optional.of(claim);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean owns(Claim claim) {
        return jdbc.query("SELECT claim_token FROM common_invoice_message_queue WHERE operation_id=? FOR UPDATE",
                (rs, row) -> rs.getString(1), claim.operationId()).stream().anyMatch(claim.token()::equals);
    }

    /** A repair click can inspect only this invoice's existing uncertain command, never dispatch it. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Claim> claimRecovery(long invoiceId, String operationId) {
        List<Claim> rows = jdbc.query("""
                SELECT operation_id,invoice_id,state,attempts FROM common_invoice_message_queue
                WHERE invoice_id=? AND operation_id=? AND state IN ('SENDING','UNKNOWN')
                  AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP(6))
                FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new Claim(rs.getString(1), rs.getLong(2), rs.getString(3),
                rs.getInt(4), UUID.randomUUID().toString()), invoiceId, operationId);
        if (rows.isEmpty()) return Optional.empty();
        Claim claim = rows.getFirst();
        jdbc.update("""
                UPDATE common_invoice_message_queue SET state='SENDING',claim_token=?,
                    lease_until=TIMESTAMPADD(MINUTE,5,CURRENT_TIMESTAMP(6)) WHERE operation_id=?
                """, claim.token(), claim.operationId());
        return Optional.of(claim);
    }

    java.time.LocalDateTime preparedAt(String operationId) {
        return jdbc.query("SELECT created_at FROM common_invoice_message_queue WHERE operation_id=?",
                (rs, row) -> rs.getTimestamp(1).toLocalDateTime(), operationId).stream().findFirst().orElse(null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void finish(Claim claim, String state, String errorCode, int delaySeconds) {
        finish(claim, state, errorCode, delaySeconds, "live_disabled".equals(errorCode));
    }

    /**
     * held: the message was kept without a send attempt (master switch, autoresponder pause, business
     * window, daily limit or interval). The claim's attempt is given back, so a night spent waiting for
     * the window never uses up the retries of the real send that follows.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void finish(Claim claim, String state, String errorCode, int delaySeconds, boolean held) {
        jdbc.update("""
                UPDATE common_invoice_message_queue SET state=?,error_code=?,claim_token=NULL,lease_until=NULL,
                    next_attempt_at=TIMESTAMPADD(SECOND,IF(replacement_operation_id IS NULL,?,86400),CURRENT_TIMESTAMP(6)),updated_at=CURRENT_TIMESTAMP(6),
                    attempts=GREATEST(0,attempts-?)
                WHERE operation_id=? AND claim_token=?
                """, state, errorCode, delaySeconds, held && claim.mayDispatch() ? 1 : 0, claim.operationId(), claim.token());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void retryKnownUnsent(String operationId) {
        var operation = status(operationId);
        if (operation != null && "FAILED".equals(operation.status())
                && ("context_changed".equals(operation.errorCode()) || "finalization_required".equals(operation.errorCode())))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                    "Сохранённая отправка требует сверки изменившегося счета");
        jdbc.update("UPDATE common_invoice_message_queue SET state='QUEUED',attempts=0,error_code=NULL,next_attempt_at=CURRENT_TIMESTAMP(6) WHERE operation_id=? AND state='FAILED'", operationId);
    }

    record Claim(String operationId, long invoiceId, String previousState, int previousAttempts, String token) {
        boolean mayDispatch() { return "QUEUED".equals(previousState) || "RETRYABLE".equals(previousState); }
    }
}
