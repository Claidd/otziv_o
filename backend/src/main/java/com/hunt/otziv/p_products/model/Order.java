package com.hunt.otziv.p_products.model;

import com.hunt.otziv.workload_shadow.holiday.StaffOrderRelease;
import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.c_companies.model.Filial;
import com.hunt.otziv.u_users.model.Manager;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.model.Worker;
import com.hunt.otziv.payments.model.InvoicePaymentMode;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

@Entity
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Table(name = "orders")
@org.hibernate.annotations.FilterDef(name = StaffOrderRelease.BOARD_FILTER,
        parameters = @org.hibernate.annotations.ParamDef(name = "staffDate", type = LocalDate.class))
@org.hibernate.annotations.Filter(name = StaffOrderRelease.BOARD_FILTER,
        condition = StaffOrderRelease.VISIBLE, deduceAliasInjectionPoints = false)
public class Order {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "order_id")
    private Long id;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    @CreationTimestamp
    @Column(name = "order_created")
    private LocalDate created;
    @UpdateTimestamp
    @Column(name = "order_changed")
    private LocalDate changed;
    @Column(name = "order_status_changed_at")
    private LocalDateTime statusChangedAt;
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name="client_message_generation",nullable=false)
    private long clientMessageGeneration;
    @Column(name="paper_invoice_automation_hold",nullable=false)
    private boolean paperInvoiceAutomationHold;
    @Column(name="paper_invoice_review_hold",nullable=false)
    private boolean paperInvoiceReviewHold;
    @Column(name = "order_pay_day")
    private LocalDate payDay;
    @Column(name = "order_amount")
    private int amount;
    @Column(name = "order_sum")
    private BigDecimal sum;
    @Column(name = "order_counter")
    private int counter;

    @Builder.Default
    @Column(name = "order_waiting_for_client")
    private boolean waitingForClient = false;

    @Column(name = "order_waiting_for_client_changed_at")
    private LocalDateTime waitingForClientChangedAt;

    @Builder.Default
    @Column(name = "order_client_text_expected")
    private boolean clientTextExpected = false;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "invoice_payment_mode", nullable = false, length = 32)
    private InvoicePaymentMode invoicePaymentMode = InvoicePaymentMode.AUTO_ROUTING;

    @Column(name="paper_billing_payer_choice_id",length=36)
    private String paperBillingPayerChoiceId;

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isBankPaperInvoice() { return invoicePaymentMode == InvoicePaymentMode.OWNER_PAPER_INVOICE; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isAutomaticInvoicePaymentMode() {return invoicePaymentMode==InvoicePaymentMode.AUTO_ROUTING;}
    public void useAutomaticInvoicePaymentMode() { invoicePaymentMode=InvoicePaymentMode.AUTO_ROUTING; }
    public void useBankPaperInvoicePaymentMode() { invoicePaymentMode=InvoicePaymentMode.OWNER_PAPER_INVOICE; }
    /** «Номер карты сотрудника» is a manager's choice for one invoice: the next order starts with the ordinary choice. */
    public void inheritInvoicePreferences(Order source) {
        invoicePaymentMode = source.getInvoicePaymentMode() == InvoicePaymentMode.EMPLOYEE_REQUISITES
                ? InvoicePaymentMode.AUTO_ROUTING : source.getInvoicePaymentMode();
        paperBillingPayerChoiceId = source.getPaperBillingPayerChoiceId();
    }

    @Column(name = "order_zametka")
    private String zametka;

    @OneToMany(mappedBy = "order",fetch = FetchType.LAZY)
    private List<OrderDetails> details;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_status")
    private OrderStatus status;

    //    каждый бот имеет Работника, который его добавлял
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_worker")
    private Worker worker;

    //    каждый бот имеет Работника, который его добавлял
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_manager")
    private Manager manager;

    @com.fasterxml.jackson.annotation.JsonIgnore
    public Long notificationManagerId() { return manager == null ? null : manager.getId(); }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public String notificationCompanyTitle() { return company == null ? "" : company.getTitle(); }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public String notificationFilialTitle() { return filial == null ? "" : filial.getTitle(); }

    //    каждый бот имеет Работника, который его добавлял
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_company")
    private Company company;
    //    каждый бот имеет Работника, который его добавлял
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_filial")
    private Filial filial;


    @Column(name = "order_complete")
    private boolean complete;

    public void setStatus(OrderStatus status) {
        if (statusChanged(this.status, status)) {
            this.statusChangedAt = LocalDateTime.now();
        }
        this.status = status;
    }

    @PrePersist
    protected void onCreate() {
        // This callback applies only to genuinely new rows, never a historical migration.
        if (clientMessageGeneration == 0) {
            clientMessageGeneration = 1;
        }
        if (statusChangedAt == null) {
            statusChangedAt = LocalDateTime.now();
        }
    }

    public boolean awaitsConfirmedPaymentCompletion() {
        return payDay == null && status != null && java.util.Set.of(
                "Публикация", "Опубликовано", "Выставлен счет", "Напоминание", "Не оплачено")
                .contains(status.getTitle());
    }

    public boolean hasPaymentDate(LocalDate date) {
        return date != null && date.equals(payDay) && status != null && "Оплачено".equals(status.getTitle());
    }

    private boolean statusChanged(OrderStatus current, OrderStatus next) {
        if (current == next) {
            return false;
        }
        if (current == null || next == null) {
            return true;
        }
        if (current.getId() != null || next.getId() != null) {
            return !Objects.equals(current.getId(), next.getId());
        }
        return !Objects.equals(current.getTitle(), next.getTitle());
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Order order)) {
            return false;
        }
        return id != null && id.equals(order.getId());
    }

    @Override
    public int hashCode() {
        // A stable class hash keeps managed entities safe inside Company's
        // Set<Order> before and after an ID is assigned or mutable fields change.
        return Order.class.hashCode();
    }

    @Override
    public String toString() {
        return "Order{" +
                "id=" + id +
                ", created=" + created +
                ", changed=" + changed +
                ", amount=" + amount +
                ", sum=" + sum +
                ", status=" + status +
                ", worker=" + worker +
                ", manager=" + manager +
                ", complete=" + complete +
                '}';
    }
}
