package com.hunt.otziv.common_billing.model;

import com.hunt.otziv.p_products.model.Order;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

// Only changed columns are written: a request working from an older snapshot (board and
// account reads refresh amounts) must not overwrite status/payment columns committed meanwhile.
@org.hibernate.annotations.DynamicUpdate
@Entity
@Getter
@Setter
@Table(name = "common_invoice_orders")
public class CommonInvoiceOrder {
    public Long orderId() {return order==null?null:order.getId();}

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "invoice_order_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invoice_id", nullable = false)
    private CommonInvoice invoice;

    @Column(name = "active_membership", nullable = false)
    private boolean activeMembership = true;

    /** Still belongs to the common total, but pays through its own ordinary route. */
    @Column(name = "ordinary_after_paper_cancel", nullable = false)
    private boolean ordinaryAfterPaperCancel;

    /** Retained historical position excluded from an active invoice after the seven-reminder archive policy. */
    @Column(name = "silence_archived_at")
    private LocalDateTime silenceArchivedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "amount_kopecks", nullable = false)
    private long amountKopecks;

    @Column(name = "original_order_status_title", length = 64)
    private String originalOrderStatusTitle;

    @Column(name = "archive_source_order_status_title", length = 64)
    private String archiveSourceOrderStatusTitle;

    @Column(nullable = false)
    private boolean ready;

    @Column(nullable = false)
    private boolean paid;

    @Column(nullable = false)
    private boolean unpaid;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "payment_method", length = 32)
    private String paymentMethod;

    /** Durable provenance of a standalone payment applied to this invoice position. */
    @Column(name = "source_payment_link_id")
    private Long sourcePaymentLinkId;

    @Column(name = "manual_paid_by", length = 160)
    private String manualPaidBy;

    @Column(name = "manual_payment_comment", length = 1000)
    private String manualPaymentComment;

    @Column(name = "manual_payment_receipt_url", length = 1024)
    private String manualPaymentReceiptUrl;

    /** Immutable V250+ typed receipt batch that settled this invoice item. */
    @Column(name = "actual_payment_evidence_reference", length = 160)
    private String actualPaymentEvidenceReference;

    /**
     * Moment when this position first became a pre-publication outlier while at
     * least one sibling position had already reached publication. The value is
     * deliberately independent from the order creation/status timestamps: a
     * transition between pre-publication statuses must not restart the timer.
     */
    @Column(name = "publication_blocker_since")
    private LocalDateTime publicationBlockerSince;

    /** Timestamp of the latest attachment to the current common invoice. */
    @Column(name = "invoice_linked_at")
    private LocalDateTime invoiceLinkedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        if (invoiceLinkedAt == null) {
            invoiceLinkedAt = now;
        }
        updatedAt = now;
    }

    public Long recordedOrderId() {
        return order == null ? null : order.getId();
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
