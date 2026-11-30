package com.hunt.otziv.payments.repository;

import com.hunt.otziv.contractor_payments.model.ContractorActualPaymentSourceKind;
import com.hunt.otziv.payments.dto.PaymentLinkAdminSummary;
import com.hunt.otziv.payments.model.ManualPaymentSource;
import com.hunt.otziv.payments.model.ManualPaymentTask;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.PaymentLinkStatus;
import com.hunt.otziv.payments.model.PaymentMethod;
import com.hunt.otziv.payments.model.PaymentProfile;
import com.hunt.otziv.payments.model.PaymentReceiptStatus;
import com.hunt.otziv.u_users.model.Manager;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PaymentLinkRepository extends JpaRepository<PaymentLink, Long> {
    @Query(value = "SELECT id FROM payment_links WHERE bad_review_bank_check_at<=:now ORDER BY bad_review_bank_check_at,id LIMIT 20", nativeQuery = true)
    List<Long> dueBadReviewBankChecks(@Param("now") LocalDateTime now);

    @Query(value = "SELECT COUNT(*) FROM payment_links WHERE order_id=:id AND bad_review_bank_check_at IS NOT NULL", nativeQuery = true)
    int pendingBadReviewBankChecks(@Param("id") long orderId);

    @Query(value = "SELECT COUNT(*) FROM bank_recipient_change WHERE target_kind='ORDER' AND target_id=:id AND state IN ('WAITING','POLLING')", nativeQuery = true)
    int pendingRecipientChanges(@Param("id") long id);

    @Query(value = "SELECT message FROM bank_recipient_change WHERE target_kind='ORDER' AND target_id=:id AND state IN ('WAITING','POLLING') ORDER BY id DESC LIMIT 1", nativeQuery = true)
    Optional<String> pendingRecipientChangeMessage(@Param("id") long id);

    @Query(value = "SELECT COUNT(*) FROM bank_recipient_change WHERE target_kind='ORDER' AND source_id=:id AND state='DONE' AND closed_status=:terminal AND replacement_id IS NOT NULL", nativeQuery = true)
    int completedBankRecipientChange(@Param("id") long id, @Param("terminal") String terminal);

    @Query(value = "SELECT COUNT(*) FROM bank_recipient_change WHERE target_kind='ORDER' AND source_id=:id AND state='DONE' AND closed_status IS NULL AND replacement_id IS NOT NULL", nativeQuery = true)
    int retiredForObservedRouteChange(@Param("id") long id);

    // A locking scalar read sees commits made while the caller waited for the order mutex,
    // even when its transaction established an earlier MySQL REPEATABLE READ snapshot.
    @Query(value="SELECT paper_bank_document_id FROM payment_links WHERE order_id=:orderId AND paper_bank_document_id IS NOT NULL FOR UPDATE",nativeQuery=true)
    List<String> findBankDocumentBindingsForUpdate(@Param("orderId") Long orderId);

    Optional<PaymentLink> findByToken(String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT link FROM PaymentLink link WHERE link.token = :token")
    Optional<PaymentLink> findByTokenForUpdate(@Param("token") String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT link FROM PaymentLink link WHERE link.id = :id")
    Optional<PaymentLink> findByIdForUpdate(@Param("id") Long id);

    @Query("SELECT link.order.id FROM PaymentLink link WHERE link.id = :id")
    Optional<Long> findOrderIdById(@Param("id") Long id);

    boolean existsByOrder_IdAndStatusIn(Long orderId, Collection<PaymentLinkStatus> statuses);

    @Query("""
        SELECT COUNT(link) > 0
        FROM PaymentLink link
        WHERE link.order.id = :orderId
          AND link.id <> :returnedLinkId
          AND link.status IN (
              com.hunt.otziv.payments.model.PaymentLinkStatus.AUTHORIZED,
              com.hunt.otziv.payments.model.PaymentLinkStatus.MANUAL_REPORTED,
              com.hunt.otziv.payments.model.PaymentLinkStatus.TEST_CONFIRMED,
              com.hunt.otziv.payments.model.PaymentLinkStatus.CONFIRMED,
              com.hunt.otziv.payments.model.PaymentLinkStatus.AMOUNT_MISMATCH,
              com.hunt.otziv.payments.model.PaymentLinkStatus.PARTIAL_REVERSED,
              com.hunt.otziv.payments.model.PaymentLinkStatus.PARTIAL_REFUNDED,
              com.hunt.otziv.payments.model.PaymentLinkStatus.NEEDS_RECONCILIATION
          )
    """)
    boolean existsOtherPaymentBlockingReturn(
            @Param("orderId") Long orderId,
            @Param("returnedLinkId") Long returnedLinkId
    );

    @Query("""
        SELECT COUNT(link) > 0
        FROM PaymentLink link
        WHERE link.order.id = :orderId
          AND link.id <> :returnedLinkId
          AND link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CANCELED
          AND link.updatedAt > :returnedAt
          AND LOWER(COALESCE(link.lastError, '')) LIKE '%оплаченным вручную%'
    """)
    boolean existsNewerManualPaidClosure(
            @Param("orderId") Long orderId,
            @Param("returnedLinkId") Long returnedLinkId,
            @Param("returnedAt") LocalDateTime returnedAt
    );

    @Query("SELECT link FROM PaymentLink link WHERE link.order.id IN :orderIds ORDER BY link.order.id, link.id")
    List<PaymentLink> findByOrderIdInForRead(@Param("orderIds") Collection<Long> orderIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT link FROM PaymentLink link WHERE link.order.id = :orderId ORDER BY link.id")
    List<PaymentLink> findByOrderIdForUpdate(@Param("orderId") Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT link
        FROM PaymentLink link
        WHERE link.order.id = :orderId
          AND link.status IN :statuses
        ORDER BY link.id
    """)
    List<PaymentLink> findByOrderIdAndStatusInForUpdate(
            @Param("orderId") Long orderId,
            @Param("statuses") Collection<PaymentLinkStatus> statuses
    );

    @Query(
            value = """
                SELECT link
                FROM PaymentLink link
                LEFT JOIN FETCH link.paymentProfile
                LEFT JOIN FETCH link.manualPaymentTask task
                LEFT JOIN FETCH link.order o
                LEFT JOIN FETCH o.company c
                LEFT JOIN FETCH c.manager cm
                LEFT JOIN FETCH cm.user
                LEFT JOIN FETCH cm.paymentProfile
                LEFT JOIN FETCH o.filial f
                LEFT JOIN FETCH f.city
                LEFT JOIN FETCH o.manager m
                LEFT JOIN FETCH m.user
                LEFT JOIN FETCH m.paymentProfile
                WHERE (:from IS NULL OR link.createdAt >= :from)
                  AND (:to IS NULL OR link.createdAt < :to)
                  AND (
                    :statusFilter = 'all'
                    OR (:statusFilter = 'active' AND link.status IN :activeStatuses)
                    OR (:statusFilter = 'paid' AND link.status IN :paidStatuses)
                    OR (:statusFilter = 'refunded' AND link.status IN :refundedStatuses)
                    OR (:statusFilter = 'failed' AND link.status IN :failedStatuses)
                    OR (:statusFilter = 'created' AND link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CREATED)
                    OR (:statusFilter = 'manual' AND link.paymentMethod IN :manualMethods)
                  )
                  AND (
                    :excludePrivilegedTargets = false
                    OR NOT EXISTS (
                      SELECT recipientRole.id
                      FROM ContractorPaymentAllocation allocation
                      JOIN allocation.recipientProfile recipientProfile
                      JOIN recipientProfile.user recipientUser
                      JOIN recipientUser.roles recipientRole
                      WHERE allocation.id = link.contractorAllocationId
                        AND recipientRole.name IN ('ROLE_ADMIN', 'ROLE_OWNER')
                    )
                  )
                  AND (
                    :searchText IS NULL
                    OR LOWER(COALESCE(c.title, '')) LIKE :searchText
                    OR LOWER(COALESCE(f.title, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.description, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.tbankPaymentId, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.tbankOrderId, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.paymentProfileName, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.tbankTerminalKey, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.payerEmail, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualPhone, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualRecipientName, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualPaymentUrl, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualPaymentButtonLabel, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualComment, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.paymentSuccessNotificationError, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.lastError, '')) LIKE :searchText
                    OR (:searchId IS NOT NULL AND (link.id = :searchId OR o.id = :searchId))
                  )
            """,
            countQuery = """
                SELECT COUNT(link)
                FROM PaymentLink link
                LEFT JOIN link.order o
                LEFT JOIN o.company c
                LEFT JOIN o.filial f
                WHERE (:from IS NULL OR link.createdAt >= :from)
                  AND (:to IS NULL OR link.createdAt < :to)
                  AND (
                    :statusFilter = 'all'
                    OR (:statusFilter = 'active' AND link.status IN :activeStatuses)
                    OR (:statusFilter = 'paid' AND link.status IN :paidStatuses)
                    OR (:statusFilter = 'refunded' AND link.status IN :refundedStatuses)
                    OR (:statusFilter = 'failed' AND link.status IN :failedStatuses)
                    OR (:statusFilter = 'created' AND link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CREATED)
                    OR (:statusFilter = 'manual' AND link.paymentMethod IN :manualMethods)
                  )
                  AND (
                    :excludePrivilegedTargets = false
                    OR NOT EXISTS (
                      SELECT recipientRole.id
                      FROM ContractorPaymentAllocation allocation
                      JOIN allocation.recipientProfile recipientProfile
                      JOIN recipientProfile.user recipientUser
                      JOIN recipientUser.roles recipientRole
                      WHERE allocation.id = link.contractorAllocationId
                        AND recipientRole.name IN ('ROLE_ADMIN', 'ROLE_OWNER')
                    )
                  )
                  AND (
                    :searchText IS NULL
                    OR LOWER(COALESCE(c.title, '')) LIKE :searchText
                    OR LOWER(COALESCE(f.title, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.description, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.tbankPaymentId, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.tbankOrderId, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.paymentProfileName, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.tbankTerminalKey, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.payerEmail, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualPhone, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualRecipientName, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualPaymentUrl, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualPaymentButtonLabel, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.manualComment, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.paymentSuccessNotificationError, '')) LIKE :searchText
                    OR LOWER(COALESCE(link.lastError, '')) LIKE :searchText
                    OR (:searchId IS NOT NULL AND (link.id = :searchId OR o.id = :searchId))
                  )
            """
    )
    Page<PaymentLink> findAdminPage(
            @Param("statusFilter") String statusFilter,
            @Param("searchText") String searchText,
            @Param("searchId") Long searchId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("activeStatuses") Collection<PaymentLinkStatus> activeStatuses,
            @Param("paidStatuses") Collection<PaymentLinkStatus> paidStatuses,
            @Param("refundedStatuses") Collection<PaymentLinkStatus> refundedStatuses,
            @Param("failedStatuses") Collection<PaymentLinkStatus> failedStatuses,
            @Param("manualMethods") Collection<PaymentMethod> manualMethods,
            @Param("excludePrivilegedTargets") boolean excludePrivilegedTargets,
            Pageable pageable
    );

    @Query("""
        SELECT new com.hunt.otziv.payments.dto.PaymentLinkAdminSummary(
            COUNT(link),
            COALESCE(SUM(link.amountKopecks), 0),
            COALESCE(SUM(CASE WHEN link.status IN :paidStatuses THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.paymentMethod IN :manualMethods AND link.status IN :manualPendingStatuses THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CONFIRMED THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CONFIRMED AND link.paymentSuccessNotifiedAt IS NOT NULL THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CONFIRMED AND link.paymentSuccessNotifiedAt IS NULL AND link.paymentSuccessNotificationError IS NOT NULL THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.status IN :refundableStatuses AND link.tbankPaymentId IS NOT NULL AND link.tbankPaymentId <> '' THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.status IN :refundedStatuses THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.status IN :rejectedStatuses THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE
                WHEN link.paymentMethod IN :manualMethods
                  AND link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CONFIRMED
                  AND link.receiptStatus = :receiptPendingStatus
                THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE
                WHEN link.paymentMethod IN :manualMethods
                  AND link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CONFIRMED
                  AND link.receiptStatus = :receiptPendingStatus
                  AND link.paidAt IS NOT NULL
                  AND link.paidAt <= :receiptOverdueBefore
                THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.status IN :activeStatuses THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CREATED THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.paymentMethod IN :manualMethods THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN link.status IN :failedStatuses THEN 1 ELSE 0 END), 0)
        )
        FROM PaymentLink link
        LEFT JOIN link.order o
        LEFT JOIN o.company c
        LEFT JOIN o.filial f
        WHERE (:from IS NULL OR link.createdAt >= :from)
          AND (:to IS NULL OR link.createdAt < :to)
          AND (
            :statusFilter = 'all'
            OR (:statusFilter = 'active' AND link.status IN :activeStatuses)
            OR (:statusFilter = 'paid' AND link.status IN :paidStatuses)
            OR (:statusFilter = 'refunded' AND link.status IN :refundedStatuses)
            OR (:statusFilter = 'failed' AND link.status IN :failedStatuses)
            OR (:statusFilter = 'created' AND link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CREATED)
            OR (:statusFilter = 'manual' AND link.paymentMethod IN :manualMethods)
          )
          AND (
            :excludePrivilegedTargets = false
            OR NOT EXISTS (
              SELECT recipientRole.id
              FROM ContractorPaymentAllocation allocation
              JOIN allocation.recipientProfile recipientProfile
              JOIN recipientProfile.user recipientUser
              JOIN recipientUser.roles recipientRole
              WHERE allocation.id = link.contractorAllocationId
                AND recipientRole.name IN ('ROLE_ADMIN', 'ROLE_OWNER')
            )
          )
          AND (
            :searchText IS NULL
            OR LOWER(COALESCE(c.title, '')) LIKE :searchText
            OR LOWER(COALESCE(f.title, '')) LIKE :searchText
            OR LOWER(COALESCE(link.description, '')) LIKE :searchText
            OR LOWER(COALESCE(link.tbankPaymentId, '')) LIKE :searchText
            OR LOWER(COALESCE(link.tbankOrderId, '')) LIKE :searchText
            OR LOWER(COALESCE(link.paymentProfileName, '')) LIKE :searchText
            OR LOWER(COALESCE(link.tbankTerminalKey, '')) LIKE :searchText
            OR LOWER(COALESCE(link.payerEmail, '')) LIKE :searchText
            OR LOWER(COALESCE(link.manualPhone, '')) LIKE :searchText
            OR LOWER(COALESCE(link.manualRecipientName, '')) LIKE :searchText
            OR LOWER(COALESCE(link.manualPaymentUrl, '')) LIKE :searchText
            OR LOWER(COALESCE(link.manualPaymentButtonLabel, '')) LIKE :searchText
            OR LOWER(COALESCE(link.manualComment, '')) LIKE :searchText
            OR LOWER(COALESCE(link.paymentSuccessNotificationError, '')) LIKE :searchText
            OR LOWER(COALESCE(link.lastError, '')) LIKE :searchText
            OR (:searchId IS NOT NULL AND (link.id = :searchId OR o.id = :searchId))
          )
    """)
    PaymentLinkAdminSummary summarizeAdminPage(
            @Param("statusFilter") String statusFilter,
            @Param("searchText") String searchText,
            @Param("searchId") Long searchId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("activeStatuses") Collection<PaymentLinkStatus> activeStatuses,
            @Param("paidStatuses") Collection<PaymentLinkStatus> paidStatuses,
            @Param("refundedStatuses") Collection<PaymentLinkStatus> refundedStatuses,
            @Param("failedStatuses") Collection<PaymentLinkStatus> failedStatuses,
            @Param("manualMethods") Collection<PaymentMethod> manualMethods,
            @Param("manualPendingStatuses") Collection<PaymentLinkStatus> manualPendingStatuses,
            @Param("refundableStatuses") Collection<PaymentLinkStatus> refundableStatuses,
            @Param("rejectedStatuses") Collection<PaymentLinkStatus> rejectedStatuses,
            @Param("receiptPendingStatus") PaymentReceiptStatus receiptPendingStatus,
            @Param("receiptOverdueBefore") LocalDateTime receiptOverdueBefore,
            @Param("excludePrivilegedTargets") boolean excludePrivilegedTargets
    );

    Optional<PaymentLink> findFirstByOrder_IdAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
            Long orderId,
            Collection<PaymentLinkStatus> statuses,
            LocalDateTime now
    );

    Optional<PaymentLink> findFirstByOrder_IdAndPaymentMethodInAndStatusInOrderByCreatedAtDesc(
            Long orderId,
            Collection<PaymentMethod> paymentMethods,
            Collection<PaymentLinkStatus> statuses
    );

    List<PaymentLink> findByOrder_IdAndStatusIn(Long orderId, Collection<PaymentLinkStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PaymentLink> findFirstByOrder_IdAndStatusAndLastErrorStartingWithOrderByPaidAtDesc(
            Long orderId,
            PaymentLinkStatus status,
            String lastErrorPrefix
    );

    @Query("""
        SELECT link.order.id
        FROM PaymentLink link
        WHERE link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CONFIRMED
          AND (link.lastError LIKE CONCAT(:lastErrorPrefix, '%')
               OR ((link.lastError IS NULL OR TRIM(link.lastError) = '')
                   AND link.confirmedAmountKopecks = link.amountKopecks
                   AND link.returnRecoveryProcessedAt IS NULL
                   AND link.order.payDay IS NULL
                   AND link.order.status.title IN ('Публикация', 'Опубликовано', 'Выставлен счет', 'Напоминание', 'Не оплачено')))
          AND link.paidAt IS NOT NULL
          AND link.paidAt <= :attemptBefore
          AND (link.order.complete = true OR link.order.counter >= link.order.amount)
          AND NOT EXISTS (
              SELECT recoveryTask.id
              FROM ReviewRecoveryTask recoveryTask
              WHERE recoveryTask.order.id = link.order.id
                AND recoveryTask.status = com.hunt.otziv.review_recovery.model.ReviewRecoveryTaskStatus.PLANNED
                AND recoveryTask.batch.status = com.hunt.otziv.review_recovery.model.ReviewRecoveryBatchStatus.OPEN
        )
        GROUP BY link.order.id
        ORDER BY MAX(link.updatedAt),
                 MIN(link.paidAt),
                 MIN(link.id)
    """)
    List<Long> findConfirmedPrepaymentRecoveryOrderIds(
            @Param("lastErrorPrefix") String lastErrorPrefix,
            @Param("attemptBefore") LocalDateTime attemptBefore,
            Pageable pageable
    );

    Optional<PaymentLink> findFirstByOrder_IdAndStatusAndLastErrorIsNullOrderByPaidAtDesc(
            Long orderId,
            PaymentLinkStatus status
    );

    @Query("""
        SELECT link.id AS id,
               link.bankReconciliationAttemptedAt AS attemptedAt,
               link.updatedAt AS updatedAt
        FROM PaymentLink link
        WHERE (link.status IN :statuses OR link.observeReplacedBank = true)
          AND link.tbankPaymentId IS NOT NULL
          AND link.tbankPaymentId <> ''
          AND link.updatedAt <= :updatedBefore
          AND (
              link.bankReconciliationAttemptedAt IS NULL
              OR link.bankReconciliationAttemptedAt <= :attemptBefore
          )
        ORDER BY link.bankReconciliationAttemptedAt ASC, link.updatedAt ASC, link.id ASC
    """)
    List<PaymentBankReconciliationCandidateView> findStatusBankReconciliationCandidates(
            @Param("statuses") Collection<PaymentLinkStatus> statuses,
            @Param("updatedBefore") LocalDateTime updatedBefore,
            @Param("attemptBefore") LocalDateTime attemptBefore,
            Pageable pageable
    );

    @Query("""
        SELECT link.id AS id,
               link.bankReconciliationAttemptedAt AS attemptedAt,
               link.updatedAt AS updatedAt
        FROM PaymentLink link
        WHERE link.bankCancelOriginStatus IS NOT NULL
          AND link.tbankPaymentId IS NOT NULL
          AND link.tbankPaymentId <> ''
          AND link.updatedAt <= :updatedBefore
          AND (
              link.bankReconciliationAttemptedAt IS NULL
              OR link.bankReconciliationAttemptedAt <= :attemptBefore
          )
        ORDER BY link.bankReconciliationAttemptedAt ASC, link.updatedAt ASC, link.id ASC
    """)
    List<PaymentBankReconciliationCandidateView> findCancelBankReconciliationCandidates(
            @Param("updatedBefore") LocalDateTime updatedBefore,
            @Param("attemptBefore") LocalDateTime attemptBefore,
            Pageable pageable
    );

    @Query("""
        SELECT link.id
        FROM PaymentLink link
        WHERE link.bankInitNonce IS NOT NULL
          AND (link.bankInitLeaseUntil IS NULL OR link.bankInitLeaseUntil <= :expiredBefore)
        ORDER BY link.bankInitLeaseUntil ASC, link.id ASC
    """)
    List<Long> findExpiredBankInitReservationIds(
            @Param("expiredBefore") LocalDateTime expiredBefore,
            Pageable pageable
    );

    @Query(value = """
        SELECT
            paid.order_id AS orderId,
            paid.confirmed_kopecks AS confirmedKopecks,
            COALESCE(checks.check_kopecks, 0) AS checkKopecks
        FROM (
            SELECT
                link.order_id,
                SUM(COALESCE(link.confirmed_amount_kopecks, link.amount_kopecks)) AS confirmed_kopecks
            FROM payment_links link
            JOIN (
                SELECT check_order, MAX(check_date) AS current_check_date
                FROM payment_check
                WHERE check_active = 1
                GROUP BY check_order
            ) current_check ON current_check.check_order = link.order_id
            WHERE link.status IN ('CONFIRMED', 'AMOUNT_MISMATCH')
              AND link.paid_at >= :paidSince
              AND link.paid_at >= TIMESTAMP(current_check.current_check_date)
            GROUP BY link.order_id
        ) paid
        JOIN (
            SELECT check_order, ROUND(SUM(check_sum) * 100) AS check_kopecks
            FROM payment_check
            WHERE check_active = 1
            GROUP BY check_order
        ) checks ON checks.check_order = paid.order_id
        WHERE paid.confirmed_kopecks <> checks.check_kopecks
        ORDER BY paid.order_id
    """, nativeQuery = true)
    List<PaymentAccountingMismatchView> findAccountingMismatches(@Param("paidSince") LocalDateTime paidSince);

    @Query("""
        SELECT DISTINCT link
        FROM PaymentLink link
        JOIN FETCH link.order o
        JOIN FETCH o.company c
        WHERE o.manager = :manager
          AND link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CONFIRMED
          AND link.paymentSuccessNotifiedAt IS NULL
          AND link.paymentSuccessNotificationError IS NOT NULL
          AND c.telegramGroupChatId IS NOT NULL
          AND (
              LOWER(link.paymentSuccessNotificationError) LIKE '%telegram%'
              OR LOWER(link.paymentSuccessNotificationError) LIKE '%supergroup%'
              OR LOWER(link.paymentSuccessNotificationError) LIKE '%migrate%'
          )
        ORDER BY link.updatedAt DESC, link.id DESC
    """)
    List<PaymentLink> findTelegramSuccessNotificationErrorsByManager(@Param("manager") Manager manager);

    @Query("""
        SELECT COALESCE(SUM(CASE
            WHEN link.confirmedAmountKopecks IS NOT NULL THEN link.confirmedAmountKopecks
            WHEN link.reservedAmountKopecks IS NOT NULL THEN link.reservedAmountKopecks
            ELSE link.amountKopecks
        END), 0)
        FROM PaymentLink link
        WHERE link.paymentProfile.id = :profileId
          AND link.paymentMethod IN :paymentMethods
          AND (link.manualSource IS NULL OR link.manualSource = com.hunt.otziv.payments.model.ManualPaymentSource.PROFILE_MONTHLY_LIMIT)
          AND link.status IN :statuses
          AND link.createdAt >= :from
          AND link.createdAt < :to
          AND (:excludedLinkId IS NULL OR link.id <> :excludedLinkId)
          AND (link.status = :confirmedStatus OR link.expiresAt > :activeAt)
    """)
    long sumManualReservedAndConfirmedForPeriod(
            @Param("profileId") Long profileId,
            @Param("paymentMethods") Collection<PaymentMethod> paymentMethods,
            @Param("statuses") Collection<PaymentLinkStatus> statuses,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("activeAt") LocalDateTime activeAt,
            @Param("confirmedStatus") PaymentLinkStatus confirmedStatus,
            @Param("excludedLinkId") Long excludedLinkId
    );

    @Query("""
        SELECT COUNT(link)
        FROM PaymentLink link
        WHERE link.paymentProfile.id = :profileId
          AND link.paymentMethod IN :paymentMethods
          AND (link.manualSource IS NULL OR link.manualSource = com.hunt.otziv.payments.model.ManualPaymentSource.PROFILE_MONTHLY_LIMIT)
          AND link.status IN :statuses
          AND link.createdAt >= :from
          AND link.createdAt < :to
          AND link.expiresAt > :activeAt
    """)
    long countManualReservedAndConfirmedForPeriod(
            @Param("profileId") Long profileId,
            @Param("paymentMethods") Collection<PaymentMethod> paymentMethods,
            @Param("statuses") Collection<PaymentLinkStatus> statuses,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("activeAt") LocalDateTime activeAt
    );

    @Query("""
        SELECT COALESCE(SUM(CASE
            WHEN link.confirmedAmountKopecks IS NOT NULL THEN link.confirmedAmountKopecks
            WHEN link.reservedAmountKopecks IS NOT NULL THEN link.reservedAmountKopecks
            ELSE link.amountKopecks
        END), 0)
        FROM PaymentLink link
        WHERE link.manualPaymentTask.id = :taskId
          AND link.paymentMethod IN :paymentMethods
          AND link.status IN :statuses
          AND (:excludedLinkId IS NULL OR link.id <> :excludedLinkId)
          AND (link.status = :confirmedStatus OR link.expiresAt > :activeAt)
    """)
    long sumManualReservedAndConfirmedForTask(
            @Param("taskId") Long taskId,
            @Param("paymentMethods") Collection<PaymentMethod> paymentMethods,
            @Param("statuses") Collection<PaymentLinkStatus> statuses,
            @Param("activeAt") LocalDateTime activeAt,
            @Param("confirmedStatus") PaymentLinkStatus confirmedStatus,
            @Param("excludedLinkId") Long excludedLinkId
    );

    @Query(value = """
        WITH manual_source AS (
            SELECT link.id, link.status, link.manual_source, link.contractor_allocation_id,
                   link.confirmed_amount_kopecks, link.reserved_amount_kopecks,
                   link.amount_kopecks, link.manual_confirmed_at, link.paid_at
            FROM payment_links link
            WHERE link.payment_method IN ('MANUAL_MOBILE_BANK', 'MANUAL_EXTERNAL_LINK')
              AND NOT EXISTS (
                  SELECT 1 FROM contractor_actual_payment_attributions attribution
                  WHERE (attribution.source_kind = 'PAYMENT_LINK' AND attribution.source_id = link.id)
                     OR attribution.evidence_id = link.id
              )
            UNION ALL
            SELECT archived.id, archived.status, archived.manual_source, archived.contractor_allocation_id,
                   archived.confirmed_amount_kopecks, archived.reserved_amount_kopecks,
                   archived.amount_kopecks, archived.manual_confirmed_at, archived.paid_at
            FROM archive_payment_links archived
            WHERE archived.payment_method IN ('MANUAL_MOBILE_BANK', 'MANUAL_EXTERNAL_LINK')
              AND NOT EXISTS (SELECT 1 FROM payment_links live WHERE live.id = archived.id)
              AND NOT EXISTS (
                  SELECT 1 FROM contractor_actual_payment_attributions attribution
                  WHERE (attribution.source_kind = 'PAYMENT_LINK' AND attribution.source_id = archived.id)
                     OR attribution.evidence_id = archived.id
              )
        ), confirmed_event AS (
            SELECT source.id AS sourceId, event.amount_kopecks AS amountKopecks,
                   event.effective_at AS effectiveAt,
                   COALESCE(source.confirmed_amount_kopecks,
                            source.reserved_amount_kopecks, source.amount_kopecks) AS expectedKopecks
            FROM manual_source source
            JOIN contractor_payment_allocations allocation
              ON allocation.id = source.contractor_allocation_id
             AND allocation.source_type = 'PAYMENT_LINK'
             AND allocation.source_id = source.id
            JOIN contractor_payment_allocation_events event
              ON event.allocation_id = allocation.id
             AND ((allocation.mode = 'LIVE' AND event.event_type = 'CONFIRMED')
                  OR (allocation.mode = 'SHADOW' AND event.event_type = 'SIMULATED_CONFIRMED'))
            WHERE source.manual_source = 'CONTRACTOR_PAYMENT_PROFILE'
        ), event_covered_source AS (
            -- Historical links may have a paid baseline that predates allocation events.
            -- Keep the old full-link fallback unless the events cover the whole receipt.
            SELECT sourceId
            FROM confirmed_event
            GROUP BY sourceId
            HAVING SUM(amountKopecks) = MAX(expectedKopecks)
        )
        SELECT receipt.sourceId AS sourceId, receipt.amountKopecks AS amountKopecks,
               receipt.effectiveAt AS effectiveAt
        FROM (
            -- Allocation events store each confirmed delta at its real effective time.
            SELECT event.sourceId, event.amountKopecks, event.effectiveAt
            FROM confirmed_event event
            JOIN event_covered_source covered ON covered.sourceId = event.sourceId
            WHERE event.effectiveAt >= :from AND event.effectiveAt < :to
            UNION ALL
            -- Old links without events keep their historical whole-link behavior.
            SELECT source.id AS sourceId,
                   COALESCE(source.confirmed_amount_kopecks,
                            source.reserved_amount_kopecks, source.amount_kopecks) AS amountKopecks,
                   COALESCE(source.manual_confirmed_at, source.paid_at) AS effectiveAt
            FROM manual_source source
            WHERE (source.manual_confirmed_at IS NOT NULL
                   OR (source.status = 'CONFIRMED' AND source.paid_at IS NOT NULL))
              AND COALESCE(source.manual_confirmed_at, source.paid_at) >= :from
              AND COALESCE(source.manual_confirmed_at, source.paid_at) < :to
              AND NOT EXISTS (
                  SELECT 1 FROM event_covered_source covered WHERE covered.sourceId = source.id
              )
        ) receipt
        ORDER BY receipt.effectiveAt, receipt.sourceId
    """, nativeQuery = true)
    List<ManualPaymentLegacyMonthlySourceProjection> findLegacyManualConfirmedForMonthlyRecipientSummary(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to
    );

    /**
     * Whom the ledger confirmed the money of the given links to: one row per LIVE allocation that holds a
     * confirmed, unreturned amount. Rows are [link id, recipient type, recipient profile id or null, recipient
     * name snapshot or null, confirmed kopecks]. Read-only, for the monthly recipient summary.
     */
    @Query(value = """
        SELECT allocation.source_id, allocation.recipient_type, allocation.recipient_profile_id,
               allocation.recipient_name_snapshot, allocation.confirmed_kopecks
        FROM contractor_payment_allocations allocation
        WHERE allocation.source_type = 'PAYMENT_LINK'
          AND allocation.source_id IN (:linkIds)
          AND allocation.mode = 'LIVE'
          AND allocation.status IN ('CONFIRMED', 'LATE_PAYMENT_AFTER_RELEASE')
          AND allocation.confirmed_kopecks > 0
          AND COALESCE(allocation.returned_kopecks, 0) = 0
        ORDER BY allocation.source_id, allocation.id
    """, nativeQuery = true)
    List<Object[]> findConfirmedRouteRecipientsForMonthlyRecipientSummary(@Param("linkIds") Collection<Long> linkIds);

    /**
     * Orders paid by «Счёт и акт» in the period, each with the owner who received the money: the
     * owner linked to the manager of the order. The bank credits such a payment to the owner's
     * account, so the link has no recipient row of its own. Archived links and orders are read too.
     */
    @Query(value = """
        SELECT receipt.sourceId AS sourceId, receipt.amountKopecks AS amountKopecks,
               receipt.effectiveAt AS effectiveAt, receipt.ownerUserId AS ownerUserId,
               owner_user.fio AS ownerName
        FROM (
            SELECT source.id AS sourceId,
                   COALESCE(source.confirmed_amount_kopecks, source.amount_kopecks) AS amountKopecks,
                   source.paid_at AS effectiveAt,
                   (SELECT MIN(owner_manager.user_id)
                    FROM managers_users owner_manager
                    JOIN users_roles owner_role_link ON owner_role_link.user_id = owner_manager.user_id
                    JOIN roles owner_role ON owner_role.id = owner_role_link.role_id
                    WHERE owner_manager.manager_id = COALESCE(
                              (SELECT live_order.order_manager FROM orders live_order
                               WHERE live_order.order_id = source.order_id),
                              (SELECT archived_order.order_manager FROM archive_orders archived_order
                               WHERE archived_order.order_id = source.order_id))
                      AND owner_role.name = 'ROLE_OWNER') AS ownerUserId
            FROM (
                SELECT link.id, link.order_id, link.confirmed_amount_kopecks, link.amount_kopecks, link.paid_at
                FROM payment_links link
                WHERE link.payment_method = 'OWNER_PAPER_INVOICE'
                  AND link.status = 'CONFIRMED'
                  AND link.paid_at >= :from AND link.paid_at < :to
                UNION ALL
                SELECT archived.id, archived.order_id, archived.confirmed_amount_kopecks,
                       archived.amount_kopecks, archived.paid_at
                FROM archive_payment_links archived
                WHERE archived.payment_method = 'OWNER_PAPER_INVOICE'
                  AND archived.status = 'CONFIRMED'
                  AND archived.paid_at >= :from AND archived.paid_at < :to
                  AND NOT EXISTS (SELECT 1 FROM payment_links live WHERE live.id = archived.id)
            ) source
            WHERE NOT EXISTS (
                SELECT 1 FROM contractor_actual_payment_attributions attribution
                WHERE (attribution.source_kind = 'PAYMENT_LINK' AND attribution.source_id = source.id)
                   OR attribution.evidence_id = source.id
            )
        ) receipt
        LEFT JOIN users owner_user ON owner_user.id = receipt.ownerUserId
        ORDER BY receipt.effectiveAt, receipt.sourceId
    """, nativeQuery = true)
    List<ManualPaymentPaperInvoiceReceiptProjection> findPaperInvoiceReceiptsForMonthlyRecipientSummary(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE PaymentLink link
        SET link.status = :expiredStatus,
            link.lastError = :reason,
            link.rowVersion = link.rowVersion + 1
        WHERE link.paymentMethod IN :paymentMethods
          AND link.status IN :statuses
          AND link.expiresAt <= :now
          AND link.paperBankDocumentId IS NULL
    """)
    int expireManualLinks(
            @Param("paymentMethods") Collection<PaymentMethod> paymentMethods,
            @Param("statuses") Collection<PaymentLinkStatus> statuses,
            @Param("expiredStatus") PaymentLinkStatus expiredStatus,
            @Param("reason") String reason,
            @Param("now") LocalDateTime now
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT link FROM PaymentLink link
        WHERE link.paymentMethod IN :paymentMethods
          AND link.status IN :statuses
          AND link.expiresAt <= :now
          AND link.paperBankDocumentId IS NULL
        ORDER BY link.id
    """)
    List<PaymentLink> findExpiredManualLinksForUpdate(
            @Param("paymentMethods") Collection<PaymentMethod> paymentMethods,
            @Param("statuses") Collection<PaymentLinkStatus> statuses,
            @Param("now") LocalDateTime now
    );

    /** Links in a state that needs a person (bank reconciliation, wrong amount), oldest first. */
    @Query("""
        SELECT link FROM PaymentLink link LEFT JOIN FETCH link.order
        WHERE link.status IN :statuses
        ORDER BY link.id
    """)
    List<PaymentLink> findAttentionLinks(
            @Param("statuses") Collection<PaymentLinkStatus> statuses,
            Pageable page
    );

    /** Client-reported manual payments nobody has checked since {@code reportedBefore}, oldest first. */
    @Query("""
        SELECT link FROM PaymentLink link LEFT JOIN FETCH link.order
        WHERE link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.MANUAL_REPORTED
          AND link.manualReportedAt IS NOT NULL
          AND link.manualReportedAt <= :reportedBefore
        ORDER BY link.manualReportedAt, link.id
    """)
    List<PaymentLink> findClientReportedBefore(
            @Param("reportedBefore") LocalDateTime reportedBefore,
            Pageable page
    );

    /** Live payment rows behind owner requests and stopped checks of «Требует решения», with their orders. */
    @Query("""
        SELECT link FROM PaymentLink link LEFT JOIN FETCH link.order
        WHERE link.id IN :ids
    """)
    List<PaymentLink> findAttentionLinksByIdIn(@Param("ids") Collection<Long> ids);

    /** Past-due links nobody started paying: candidates only, the expiry re-checks each one under its locks. */
    @Query("""
        SELECT link.id FROM PaymentLink link
        WHERE link.id > :afterId
          AND link.status IN :statuses
          AND link.expiresAt <= :now
          AND link.paperBankDocumentId IS NULL
          AND link.paperInvoiceIssuedAt IS NULL
          AND link.manualReportedAt IS NULL
          AND (link.bankInitNonce IS NULL OR link.bankInitNonce = '')
        ORDER BY link.id
    """)
    List<Long> findPastDueUnstartedLinkIds(
            @Param("afterId") long afterId,
            @Param("statuses") Collection<PaymentLinkStatus> statuses,
            @Param("now") LocalDateTime now,
            Pageable page
    );

    /**
     * Card transfer instructions still awaited on orders banned before the given moment: candidates only, the
     * closing re-checks each one under its locks.
     */
    @Query("""
        SELECT link.id FROM PaymentLink link
        WHERE link.id > :afterId
          AND link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.WAITING_MANUAL_PAYMENT
          AND link.paymentMethod IN :cardMethods
          AND link.order.status.title = :bannedStatus
          AND (link.order.statusChangedAt IS NULL OR link.order.statusChangedAt <= :bannedBefore)
          AND link.paperBankDocumentId IS NULL
          AND link.paperInvoiceIssuedAt IS NULL
          AND link.manualReportedAt IS NULL
          AND link.manualActualRecipientFrozenAt IS NULL
        ORDER BY link.id
    """)
    List<Long> findAwaitedCardInstructionIdsOfBannedOrders(
            @Param("afterId") long afterId,
            @Param("cardMethods") Collection<PaymentMethod> cardMethods,
            @Param("bannedStatus") String bannedStatus,
            @Param("bannedBefore") LocalDateTime bannedBefore,
            Pageable page
    );

    /** 1 when the order of the link has had the given status since before the given moment, otherwise 0. */
    @Query("""
        SELECT COUNT(link) FROM PaymentLink link
        WHERE link.id = :linkId
          AND link.order.status.title = :status
          AND (link.order.statusChangedAt IS NULL OR link.order.statusChangedAt <= :since)
    """)
    long countLinkOfOrderInStatusSince(
            @Param("linkId") Long linkId,
            @Param("status") String status,
            @Param("since") LocalDateTime since
    );

    @Query("""
        SELECT link
        FROM PaymentLink link
        LEFT JOIN FETCH link.paymentProfile
        LEFT JOIN FETCH link.order o
        LEFT JOIN FETCH o.company c
        LEFT JOIN FETCH c.manager cm
        LEFT JOIN FETCH cm.user
        LEFT JOIN FETCH cm.paymentProfile
        LEFT JOIN FETCH o.filial f
        LEFT JOIN FETCH f.city
        LEFT JOIN FETCH o.manager m
        LEFT JOIN FETCH m.user
        LEFT JOIN FETCH m.paymentProfile
        WHERE link.token = :token
    """)
    Optional<PaymentLink> findByTokenWithOrder(@Param("token") String token);

    @Query("""
        SELECT link
        FROM PaymentLink link
        LEFT JOIN FETCH link.paymentProfile
        LEFT JOIN FETCH link.order o
        LEFT JOIN FETCH o.company c
        LEFT JOIN FETCH c.manager cm
        LEFT JOIN FETCH cm.user
        LEFT JOIN FETCH cm.paymentProfile
        LEFT JOIN FETCH o.filial f
        LEFT JOIN FETCH f.city
        LEFT JOIN FETCH o.manager m
        LEFT JOIN FETCH m.user
        LEFT JOIN FETCH m.paymentProfile
        LEFT JOIN FETCH o.worker w
        LEFT JOIN FETCH w.user
        WHERE link.id = :id
    """)
    Optional<PaymentLink> findByIdWithOrder(@Param("id") Long id);

    /**
     * Finds public payment instructions created after the contractor-routing
     * rollout that have not received a shadow decision yet. The durable
     * payment_links row is the retry source when an afterCommit callback was
     * interrupted by a process restart or a temporary database error.
     */
    @Query(value = """
        SELECT link.id
        FROM payment_links link
        WHERE link.created_at >= :startedAt
          AND (
              link.shadow_route_generation IS NOT NULL
              OR link.created_at >= :preparationStartedAt
          )
          AND link.reserved_amount_kopecks IS NOT NULL
          AND NOT EXISTS (
              SELECT 1
              FROM contractor_payment_allocations allocation
              WHERE allocation.mode = 'SHADOW'
                AND allocation.source_type = 'PAYMENT_LINK'
                AND allocation.source_id = link.id
                AND (
                    link.shadow_route_generation IS NULL
                    OR allocation.source_generation_snapshot = link.shadow_route_generation
                )
          )
          AND NOT EXISTS (
              SELECT 1
              FROM contractor_shadow_backfill_claims claim
              WHERE claim.claim_key = CONCAT('PAYMENT_LINK:', link.id)
                AND (
                    claim.completed_at IS NOT NULL
                    OR claim.lease_until >= :now
                    OR claim.next_retry_at > :now
                )
          )
        ORDER BY link.created_at, link.id
    """, nativeQuery = true)
    List<Long> findMissingContractorShadowRouteIds(
            @Param("startedAt") LocalDateTime startedAt,
            @Param("preparationStartedAt") LocalDateTime preparationStartedAt,
            @Param("now") LocalDateTime now,
            Pageable pageable
    );

    @Query(value = """
        SELECT EXISTS (
            SELECT 1
            FROM contractor_actual_payment_attributions attribution
            WHERE attribution.source_kind = 'PAYMENT_LINK'
              AND attribution.source_id = :originalLinkId
              AND attribution.evidence_id = :evidenceId
        )
    """, nativeQuery = true)
    boolean existsContractorActualPaymentAttribution(
            @Param("originalLinkId") Long originalLinkId,
            @Param("evidenceId") Long evidenceId
    );

    /**
     * Manual mobile-bank evidence is stored as a separate CONFIRMED payment
     * row while the original T-Bank row remains terminal/cancelled. This query
     * lets the contractor journal catch up if the immediate afterCommit hook
     * did not run.
     */
    @Query(value = """
        SELECT DISTINCT evidence.contractor_evidence_original_link_id AS originalLinkId,
               evidence.id AS evidenceLinkId,
               evidence.paid_at AS paidAt
        FROM payment_links evidence
        JOIN contractor_payment_allocations allocation
          ON (allocation.mode = 'LIVE' OR (:includeShadow = TRUE AND allocation.mode = 'SHADOW'))
         AND allocation.source_type = 'PAYMENT_LINK'
         AND allocation.source_id = evidence.contractor_evidence_original_link_id
         AND allocation.recipient_profile_id IS NOT NULL
         AND allocation.attempt_no = (
             SELECT MAX(latest.attempt_no)
             FROM contractor_payment_allocations latest
             WHERE latest.mode = allocation.mode
               AND latest.source_type = allocation.source_type
               AND latest.source_id = allocation.source_id
         )
        WHERE evidence.contractor_evidence_original_link_id IS NOT NULL
          AND evidence.updated_at >= :startedAt
          AND evidence.status = 'CONFIRMED'
          AND evidence.payment_method = 'MANUAL_MOBILE_BANK'
          AND NOT EXISTS (
              SELECT 1
              FROM contractor_actual_payment_attributions attribution
              WHERE attribution.source_kind = 'PAYMENT_LINK'
                AND attribution.source_id = evidence.contractor_evidence_original_link_id
                AND attribution.evidence_id = evidence.id
          )
          AND NOT EXISTS (
              SELECT 1
              FROM contractor_payment_allocation_events event
              WHERE event.allocation_id = allocation.id
                AND event.external_ref = CONCAT('MANUAL_EVIDENCE:', evidence.id)
          )
          AND NOT EXISTS (
              SELECT 1
              FROM contractor_shadow_backfill_claims claim
              WHERE claim.claim_key = CONCAT('MANUAL_EVIDENCE:', evidence.id)
                AND (
                    claim.completed_at IS NOT NULL
                    OR claim.lease_until >= :now
                    OR claim.next_retry_at > :now
                )
          )
        ORDER BY evidence.paid_at, evidence.id
    """, nativeQuery = true)
    List<ManualCardShadowEvidenceView> findUnrecordedContractorManualCardEvidence(
            @Param("startedAt") LocalDateTime startedAt,
            @Param("includeShadow") boolean includeShadow,
            @Param("now") LocalDateTime now,
            Pageable pageable
    );

    @Query("""
        SELECT link
        FROM PaymentLink link
        LEFT JOIN FETCH link.paymentProfile
        LEFT JOIN FETCH link.order o
        LEFT JOIN FETCH o.company c
        LEFT JOIN FETCH c.manager cm
        LEFT JOIN FETCH cm.user
        LEFT JOIN FETCH cm.paymentProfile
        LEFT JOIN FETCH o.filial
        LEFT JOIN FETCH o.manager m
        LEFT JOIN FETCH m.user
        LEFT JOIN FETCH m.paymentProfile
        WHERE link.tbankOrderId = :orderId
    """)
    Optional<PaymentLink> findByTbankOrderIdWithOrder(@Param("orderId") String orderId);

    @Query("""
        SELECT link
        FROM PaymentLink link
        LEFT JOIN FETCH link.paymentProfile
        LEFT JOIN FETCH link.order o
        LEFT JOIN FETCH o.company c
        LEFT JOIN FETCH c.manager cm
        LEFT JOIN FETCH cm.user
        LEFT JOIN FETCH cm.paymentProfile
        LEFT JOIN FETCH o.filial
        LEFT JOIN FETCH o.manager m
        LEFT JOIN FETCH m.user
        LEFT JOIN FETCH m.paymentProfile
        WHERE link.tbankPaymentId = :paymentId
    """)
    Optional<PaymentLink> findByTbankPaymentIdWithOrder(@Param("paymentId") String paymentId);

    @Query("""
        SELECT link
        FROM PaymentLink link
        LEFT JOIN FETCH link.paymentProfile
        LEFT JOIN FETCH link.order o
        LEFT JOIN FETCH o.company c
        LEFT JOIN FETCH c.manager cm
        LEFT JOIN FETCH cm.user
        LEFT JOIN FETCH cm.paymentProfile
        LEFT JOIN FETCH o.filial
        LEFT JOIN FETCH o.manager m
        LEFT JOIN FETCH m.user
        LEFT JOIN FETCH m.paymentProfile
        WHERE link.status = com.hunt.otziv.payments.model.PaymentLinkStatus.CONFIRMED
          AND link.paymentSuccessNotifiedAt IS NULL
          AND link.paymentSuccessNotificationRetryEligible = true
          AND (
            (LOWER(COALESCE(c.urlChat, '')) LIKE '%chat.whatsapp.com%'
              AND c.groupId IS NOT NULL
              AND TRIM(c.groupId) <> '')
            OR ((
                  LOWER(COALESCE(c.urlChat, '')) LIKE '%t.me/%'
                  OR LOWER(COALESCE(c.urlChat, '')) LIKE '%telegram.me/%'
                  OR LOWER(COALESCE(c.urlChat, '')) LIKE '%telegram.dog/%'
                  OR LOWER(COALESCE(c.urlChat, '')) LIKE 'tg://resolve?%'
                )
                AND c.telegramGroupChatId IS NOT NULL)
            OR (LOWER(COALESCE(c.urlChat, '')) LIKE '%max.ru%'
                AND c.maxGroupChatId IS NOT NULL)
          )
        ORDER BY link.updatedAt ASC, link.id ASC
    """)
    List<PaymentLink> findSuccessNotificationRetryCandidates(Pageable pageable);

    interface ManualCardShadowEvidenceView {
        Long getOriginalLinkId();

        Long getEvidenceLinkId();

        LocalDateTime getPaidAt();
    }
}
