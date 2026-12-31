package com.hunt.otziv.r_review.model;

import com.hunt.otziv.b_bots.model.Bot;
import com.hunt.otziv.c_categories.model.Category;
import com.hunt.otziv.c_categories.model.SubCategory;
import com.hunt.otziv.c_companies.model.Filial;
import com.hunt.otziv.p_products.model.OrderDetails;
import com.hunt.otziv.p_products.model.Product;
import com.hunt.otziv.r_review.utils.ReviewTextPolicy;
import com.hunt.otziv.u_users.model.Worker;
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
import java.util.Objects;

@Entity
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Table(name = "reviews")
public class Review {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "review_id")
    private Long id;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    @Column(name = "review_text")
    private String text;
    @Column(name = "review_text_ready_at")
    private LocalDateTime textReadyAt;
    @Column(name = "review_text_ready_worker_id")
    private Long textReadyWorkerId;
    @Column(name = "review_answer")
    private String answer;
    @CreationTimestamp
    @Column(name = "review_created")
    private LocalDate created;
    @CreationTimestamp
    @Column(name = "review_created_at", updatable = false)
    private LocalDateTime createdAt;
    @UpdateTimestamp
    @Column(name = "review_changed")
    private LocalDate changed;
    @Column(name = "review_publish_date")
    private LocalDate publishedDate;
    // Earliest day the walk can enter the queue. The publication date remains independent.
    @Column(name = "review_walk_available_from")
    private LocalDate walkAvailableFrom;
    @Column(name = "review_vigul")
    private boolean vigul;
    @Column(name = "review_vigul_changed_at")
    private LocalDateTime vigulChangedAt;
    @Column(name = "review_account_walk_delay_days", nullable = false)
    private int accountWalkDelayDays;
    @Column(name = "review_account_walk_delay_bot_id")
    private Long accountWalkDelayBotId;
    @Column(name = "review_account_walk_not_before")
    private LocalDate accountWalkNotBefore;
    @Column(name = "review_publish")
    private boolean publish;
    @Column(name = "review_published_marked_at")
    private LocalDateTime publishedMarkedAt;
    @Builder.Default
    @Column(name = "review_external_confirm_status", nullable = false)
    private String externalConfirmStatus = "PENDING";
    @Column(name = "review_external_confirmed_at")
    private LocalDateTime externalConfirmedAt;
    @Column(name = "review_external_confirm_screenshot_url")
    private String externalConfirmScreenshotUrl;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "review_category")
    private Category category;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "review_subcategory")
    private SubCategory subCategory;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "review_bot")
    private Bot bot;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "review_order_details", updatable = false)
    private OrderDetails orderDetails;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "review_filial")
    private Filial filial;
    //    каждый бот имеет Работника, который его добавлял
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "review_worker")
    private Worker worker;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "review_product")
    private Product product;

    @Column(name = "review_price")
    private BigDecimal price;

    @Column(name = "review_url")
    private String url;

    @Transient
    private boolean textReadyWhenLoaded;
    @Transient
    private boolean vigulWhenLoaded;

    @PostLoad
    void rememberTrackedState() {
        rememberTextReadiness();
        rememberVigulState();
    }

    void rememberTextReadiness() {
        textReadyWhenLoaded = !ReviewTextPolicy.isBlankOrPlaceholder(text);
    }

    void rememberVigulState() {
        vigulWhenLoaded = vigul;
    }

    @PrePersist
    void markInitialTrackedState() {
        markInitialTextReadyAt();
        markInitialVigulState();
    }

    void markInitialTextReadyAt() {
        if (textReadyAt == null && !ReviewTextPolicy.isBlankOrPlaceholder(text)) {
            textReadyAt = LocalDateTime.now();
            textReadyWorkerId = worker == null ? null : worker.getId();
        }
    }

    void markInitialVigulState() {
        if (vigulChangedAt == null) {
            vigulChangedAt = LocalDateTime.now();
        }
        vigulWhenLoaded = vigul;
    }

    @PreUpdate
    void markTrackedTransitions() {
        markTextReadyTransition();
        markVigulTransition();
    }

    void markTextReadyTransition() {
        if (textReadyAt == null
                && !textReadyWhenLoaded
                && !ReviewTextPolicy.isBlankOrPlaceholder(text)) {
            textReadyAt = LocalDateTime.now();
            textReadyWorkerId = worker == null ? null : worker.getId();
        }
    }

    void markVigulTransition() {
        if (vigul != vigulWhenLoaded) {
            vigulChangedAt = LocalDateTime.now();
        }
    }

    @PostUpdate
    void rememberUpdatedTrackedState() {
        textReadyWhenLoaded = !ReviewTextPolicy.isBlankOrPlaceholder(text);
        vigulWhenLoaded = vigul;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Review review = (Review) o;
        return publish == review.publish && Objects.equals(id, review.id) && Objects.equals(text, review.text) && Objects.equals(answer, review.answer) && Objects.equals(created, review.created) && Objects.equals(changed, review.changed) && Objects.equals(publishedDate, review.publishedDate);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, text, answer, created, changed, publishedDate, publish);
    }

    @Override
    public String toString() {
        return "Review{" +
                "id=" + id +
                ", text='" + text + '\'' +
                ", answer='" + answer + '\'' +
                ", created=" + created +
                ", changed=" + changed +
                ", publishedDate=" + publishedDate +
                ", publish=" + publish +
                '}';
    }
}
