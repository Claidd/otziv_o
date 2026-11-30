package com.hunt.otziv.payments.service;

import com.hunt.otziv.common_billing.repository.CommonInvoiceRepository;
import com.hunt.otziv.contractor_payments.model.ContractorActualPaymentAttribution;
import com.hunt.otziv.contractor_payments.model.ContractorActualPaymentSourceKind;
import com.hunt.otziv.contractor_payments.model.ContractorCashDestinationKind;
import com.hunt.otziv.contractor_payments.model.ContractorRecipientType;
import com.hunt.otziv.contractor_payments.repository.ContractorActualPaymentAttributionRepository;
import com.hunt.otziv.payments.dto.ManualPaymentRecipientMonthlySummaryItem;
import com.hunt.otziv.payments.dto.ManualPaymentRecipientMonthlySummaryResponse;
import com.hunt.otziv.payments.model.ManualPaymentTaskAccountingTargetKind;
import com.hunt.otziv.payments.repository.ManualPaymentLegacyMonthlySourceProjection;
import com.hunt.otziv.payments.repository.ManualPaymentPaperInvoiceReceiptProjection;
import com.hunt.otziv.payments.repository.PaymentLinkRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ManualPaymentRecipientMonthlySummaryService {

    static final String LEGACY_UNKNOWN_KEY = "LEGACY:UNATTRIBUTED";
    static final String LEGACY_UNKNOWN_LABEL = "Получатель не указан (старые оплаты без атрибуции)";
    static final String PAPER_INVOICE_OWNER_KEY = "OWNER:PAPER_INVOICE";
    static final String PAPER_INVOICE_LABEL_SUFFIX = " (счёт и акт Точки)";

    private final ContractorActualPaymentAttributionRepository attributionRepository;
    private final PaymentLinkRepository paymentLinkRepository;
    private final CommonInvoiceRepository commonInvoiceRepository;

    @Transactional(readOnly = true)
    public ManualPaymentRecipientMonthlySummaryResponse summary(String month) {
        YearMonth selectedMonth = parseMonth(month);
        LocalDateTime from = selectedMonth.atDay(1).atStartOfDay();
        LocalDateTime to = selectedMonth.plusMonths(1).atDay(1).atStartOfDay();
        Map<String, RecipientAccumulator> recipients = new LinkedHashMap<>();
        Set<SourceKey> allSources = new HashSet<>();

        for (ContractorActualPaymentAttribution row : safeList(
                attributionRepository
                        .findAllByEffectiveAtGreaterThanEqualAndEffectiveAtLessThanOrderByEffectiveAtAscIdAsc(
                                from, to))) {
            if (row == null || row.getSourceKind() == null || row.getSourceId() == null) {
                continue;
            }
            RecipientDescriptor descriptor = descriptor(row);
            SourceKey source = new SourceKey(row.getSourceKind(), row.getSourceId());
            recipients.computeIfAbsent(descriptor.key(), ignored -> new RecipientAccumulator(descriptor))
                    .add(source, row.getAmountKopecks(), row.getEffectiveAt());
            allSources.add(source);
        }

        RecipientAccumulator legacy = null;
        List<ManualPaymentLegacyMonthlySourceProjection> linkRows = safeList(
                paymentLinkRepository.findLegacyManualConfirmedForMonthlyRecipientSummary(from, to));
        legacy = addLegacy(
                legacy,
                linkRows,
                ContractorActualPaymentSourceKind.PAYMENT_LINK,
                allSources,
                recipients,
                routeRecipients(linkRows)
        );
        List<ManualPaymentLegacyMonthlySourceProjection> invoiceRows = safeList(
                commonInvoiceRepository.findLegacyManualConfirmedForMonthlyRecipientSummary(from, to));
        legacy = addLegacy(
                legacy,
                invoiceRows,
                ContractorActualPaymentSourceKind.COMMON_INVOICE,
                allSources,
                recipients,
                paperInvoiceOwners(invoiceRows)
        );
        if (legacy != null) {
            recipients.put(LEGACY_UNKNOWN_KEY, legacy);
        }
        // An order paid by «Счёт и акт» has no recipient row either: the bank credits the owner.
        for (ManualPaymentPaperInvoiceReceiptProjection row : safeList(
                paymentLinkRepository.findPaperInvoiceReceiptsForMonthlyRecipientSummary(from, to))) {
            if (row == null || row.getSourceId() == null) {
                continue;
            }
            RecipientDescriptor owner = RecipientDescriptor.paperInvoiceOwner(row.getOwnerUserId(), row.getOwnerName());
            SourceKey source = new SourceKey(ContractorActualPaymentSourceKind.PAYMENT_LINK, row.getSourceId());
            recipients.computeIfAbsent(owner.key(), ignored -> new RecipientAccumulator(owner))
                    .add(source, row.getAmountKopecks() == null ? 0L : row.getAmountKopecks(), row.getEffectiveAt());
            allSources.add(source);
        }

        List<ManualPaymentRecipientMonthlySummaryItem> items = new ArrayList<>(recipients.size());
        for (RecipientAccumulator recipient : recipients.values()) {
            items.add(recipient.toItem());
        }
        items.sort(Comparator
                .comparingLong(ManualPaymentRecipientMonthlySummaryItem::amountKopecks)
                .reversed()
                .thenComparing(
                        item -> normalize(item.accountingRecipientLabel()),
                        String.CASE_INSENSITIVE_ORDER
                ));
        long totalAmountKopecks = items.stream()
                .mapToLong(ManualPaymentRecipientMonthlySummaryItem::amountKopecks)
                .sum();

        return new ManualPaymentRecipientMonthlySummaryResponse(
                selectedMonth.toString(),
                selectedMonth.atDay(1),
                selectedMonth.plusMonths(1).atDay(1),
                items.size(),
                allSources.size(),
                totalAmountKopecks,
                BigDecimal.valueOf(totalAmountKopecks, 2),
                List.copyOf(items)
        );
    }

    private RecipientAccumulator addLegacy(
            RecipientAccumulator accumulator,
            Collection<ManualPaymentLegacyMonthlySourceProjection> rows,
            ContractorActualPaymentSourceKind sourceKind,
            Set<SourceKey> allSources,
            Map<String, RecipientAccumulator> recipients,
            Map<Long, RecipientDescriptor> paperInvoiceOwners
    ) {
        RecipientAccumulator result = accumulator;
        for (ManualPaymentLegacyMonthlySourceProjection row : rows) {
            if (row == null || row.getSourceId() == null) {
                continue;
            }
            long amountKopecks = row.getAmountKopecks() == null ? 0L : row.getAmountKopecks();
            if (amountKopecks <= 0) {
                continue;
            }
            SourceKey source = new SourceKey(sourceKind, row.getSourceId());
            allSources.add(source);
            RecipientDescriptor owner = paperInvoiceOwners.get(row.getSourceId());
            if (owner != null) {
                // The recipient is known without an actual-recipient row: «Счёт и акт» credited the owner's
                // account, or the confirmed allocation of the link names who the money was counted to.
                recipients.computeIfAbsent(owner.key(), ignored -> new RecipientAccumulator(owner))
                        .add(source, amountKopecks, row.getEffectiveAt());
                continue;
            }
            if (result == null) {
                result = new RecipientAccumulator(RecipientDescriptor.legacy());
            }
            result.add(source, amountKopecks, row.getEffectiveAt());
        }
        return result;
    }

    /**
     * Invoices of these rows that were paid by «Счёт и акт». Such a payment has no recipient row of
     * its own (no reserve is made for a paper invoice), but its recipient is not unknown: it is the
     * owner linked to the manager of the invoice.
     */
    private Map<Long, RecipientDescriptor> paperInvoiceOwners(List<ManualPaymentLegacyMonthlySourceProjection> rows) {
        Set<Long> invoiceIds = new HashSet<>();
        for (ManualPaymentLegacyMonthlySourceProjection row : rows) {
            if (row != null && row.getSourceId() != null) {
                invoiceIds.add(row.getSourceId());
            }
        }
        if (invoiceIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, RecipientDescriptor> owners = new LinkedHashMap<>();
        // Rows are [invoice id, owner user id or null, owner name or null].
        for (Object[] paper : safeList(commonInvoiceRepository.findPaperInvoiceOwnersForMonthlyRecipientSummary(invoiceIds))) {
            if (paper != null && paper.length >= 3 && paper[0] instanceof Number invoiceId) {
                owners.put(invoiceId.longValue(), RecipientDescriptor.paperInvoiceOwner(
                        paper[1] instanceof Number ownerUserId ? ownerUserId.longValue() : null,
                        paper[2] == null ? null : paper[2].toString()));
            }
        }
        return owners;
    }

    /**
     * Recipients of transfers that have no actual-recipient row but whose money the ledger did confirm to one
     * recipient: the confirmed LIVE allocation of the link names the owner or a profile. Such transfers were closed
     * by a change of the order status before the recipient was asked for (14–21.10.2026), and stood in the summary
     * as «получатель не указан». A link is taken only when exactly one allocation confirmed exactly the amount the
     * summary counts for it; anything else stays unknown.
     */
    private Map<Long, RecipientDescriptor> routeRecipients(List<ManualPaymentLegacyMonthlySourceProjection> rows) {
        Map<Long, Long> amountByLink = new LinkedHashMap<>();
        for (ManualPaymentLegacyMonthlySourceProjection row : rows) {
            if (row != null && row.getSourceId() != null && row.getAmountKopecks() != null && row.getAmountKopecks() > 0) {
                amountByLink.merge(row.getSourceId(), row.getAmountKopecks(), Math::addExact);
            }
        }
        if (amountByLink.isEmpty()) {
            return Map.of();
        }
        Map<Long, RecipientDescriptor> known = new LinkedHashMap<>();
        Set<Long> ambiguous = new HashSet<>();
        // Rows are [link id, recipient type, profile id or null, recipient name or null, confirmed kopecks].
        for (Object[] row : safeList(
                paymentLinkRepository.findConfirmedRouteRecipientsForMonthlyRecipientSummary(amountByLink.keySet()))) {
            if (row == null || row.length < 5 || !(row[0] instanceof Number linkNumber)) {
                continue;
            }
            Long linkId = linkNumber.longValue();
            RecipientDescriptor recipient = routeRecipient(
                    row[1] == null ? null : row[1].toString(),
                    row[2] instanceof Number profile ? profile.longValue() : null,
                    row[3] == null ? null : row[3].toString());
            Long expected = amountByLink.get(linkId);
            boolean exact = row[4] instanceof Number confirmed && expected != null && confirmed.longValue() == expected;
            if (recipient == null || !exact || known.containsKey(linkId)) {
                // Two confirmed allocations, another amount or an unreadable recipient: not ours to decide.
                ambiguous.add(linkId);
                continue;
            }
            known.put(linkId, recipient);
        }
        known.keySet().removeAll(ambiguous);
        return known;
    }

    private RecipientDescriptor routeRecipient(String recipientType, Long profileId, String nameSnapshot) {
        final ContractorRecipientType type;
        try {
            type = recipientType == null ? null : ContractorRecipientType.valueOf(recipientType.trim());
        } catch (IllegalArgumentException unknownType) {
            return null;
        }
        if (type == ContractorRecipientType.OWNER) {
            return new RecipientDescriptor(
                    "OWNER", "Владелец", ContractorCashDestinationKind.OWNER, ContractorRecipientType.OWNER,
                    null, null, null, null, true
            );
        }
        if ((type == ContractorRecipientType.SPECIALIST || type == ContractorRecipientType.MANAGER) && profileId != null) {
            String label = normalize(nameSnapshot);
            if (label.isBlank()) {
                label = recipientTypeLabel(type) + " · профиль №" + profileId;
            }
            return new RecipientDescriptor(
                    "PROFILE:" + profileId, label, ContractorCashDestinationKind.CONTRACTOR_PROFILE, type,
                    profileId, null, null, null, true
            );
        }
        return null;
    }

    private RecipientDescriptor descriptor(ContractorActualPaymentAttribution row) {
        ContractorCashDestinationKind kind = row.getActualCashDestinationKind();
        if (kind == ContractorCashDestinationKind.OWNER) {
            return new RecipientDescriptor(
                    "OWNER", "Владелец", kind, ContractorRecipientType.OWNER,
                    null, null, null, null, true
            );
        }
        if (kind == ContractorCashDestinationKind.CONTRACTOR_PROFILE
                && row.getActualRecipientProfileId() != null) {
            Long profileId = row.getActualRecipientProfileId();
            ContractorRecipientType type = row.getActualRecipientType();
            String label = normalize(row.getActualRecipientNameSnapshot());
            if (label.isBlank()) {
                label = recipientTypeLabel(type) + " · профиль №" + profileId;
            }
            return new RecipientDescriptor(
                    "PROFILE:" + profileId,
                    label,
                    kind,
                    type,
                    profileId,
                    null,
                    null,
                    null,
                    true
            );
        }
        if (kind == ContractorCashDestinationKind.MANUAL_PAYMENT_TASK
                && row.getActualManualPaymentTaskId() != null) {
            Long taskId = row.getActualManualPaymentTaskId();
            Long generation = row.getActualManualPaymentTaskGeneration();
            ManualPaymentTaskAccountingTargetKind targetKind = row.getActualManualPaymentTaskTargetKind();
            if (targetKind == ManualPaymentTaskAccountingTargetKind.OWNER) {
                return new RecipientDescriptor(
                        "OWNER", "Владелец", ContractorCashDestinationKind.OWNER,
                        ContractorRecipientType.OWNER, null, null, null, null, true
                );
            }
            if ((targetKind == ManualPaymentTaskAccountingTargetKind.SPECIALIST
                    || targetKind == ManualPaymentTaskAccountingTargetKind.MANAGER)
                    && row.getActualRecipientProfileId() != null) {
                Long profileId = row.getActualRecipientProfileId();
                ContractorRecipientType type = targetKind == ManualPaymentTaskAccountingTargetKind.SPECIALIST
                        ? ContractorRecipientType.SPECIALIST : ContractorRecipientType.MANAGER;
                String label = normalize(row.getActualRecipientNameSnapshot());
                if (label.isBlank()) {
                    label = recipientTypeLabel(type) + " · профиль №" + profileId;
                }
                return new RecipientDescriptor(
                        "PROFILE:" + profileId,
                        label,
                        ContractorCashDestinationKind.CONTRACTOR_PROFILE,
                        type,
                        profileId,
                        null,
                        null,
                        null,
                        true
                );
            }
            if (targetKind != ManualPaymentTaskAccountingTargetKind.EXTERNAL_TASK) {
                return unknownDescriptor(row, kind);
            }
            String label = normalize(row.getActualRecipientNameSnapshot());
            if (label.isBlank()) {
                label = "Внешний получатель";
            }
            return new RecipientDescriptor(
                    "TASK:" + taskId + ":" + (generation == null ? "?" : generation),
                    label + " · платёжное задание №" + taskId,
                    kind,
                    row.getActualRecipientType(),
                    row.getActualRecipientProfileId(),
                    taskId,
                    generation,
                    targetKind,
                    true
            );
        }
        return unknownDescriptor(row, kind);
    }

    private RecipientDescriptor unknownDescriptor(
            ContractorActualPaymentAttribution row,
            ContractorCashDestinationKind kind
    ) {
        return new RecipientDescriptor(
                "ATTRIBUTION:UNKNOWN:" + (kind == null ? "NULL" : kind.name()),
                "Получатель атрибуции не определён",
                kind,
                row.getActualRecipientType(),
                row.getActualRecipientProfileId(),
                row.getActualManualPaymentTaskId(),
                row.getActualManualPaymentTaskGeneration(),
                row.getActualManualPaymentTaskTargetKind(),
                false
        );
    }

    private String recipientTypeLabel(ContractorRecipientType type) {
        if (type == ContractorRecipientType.SPECIALIST) {
            return "Специалист";
        }
        if (type == ContractorRecipientType.MANAGER) {
            return "Менеджер";
        }
        if (type == ContractorRecipientType.OWNER) {
            return "Владелец";
        }
        return "Получатель";
    }

    private YearMonth parseMonth(String value) {
        String clean = normalize(value);
        if (clean.isBlank()) {
            return YearMonth.now();
        }
        try {
            return YearMonth.parse(clean);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Укажите месяц в формате YYYY-MM",
                    e
            );
        }
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private <T> List<T> safeList(List<T> values) {
        return values == null ? List.of() : values;
    }

    private record SourceKey(ContractorActualPaymentSourceKind kind, Long id) {
    }

    private record RecipientDescriptor(
            String key,
            String label,
            ContractorCashDestinationKind destinationKind,
            ContractorRecipientType recipientType,
            Long recipientProfileId,
            Long taskId,
            Long taskGeneration,
            ManualPaymentTaskAccountingTargetKind taskTargetKind,
            boolean attributionKnown
    ) {
        /** The owner who received a «Счёт и акт» payment; a manager without an owner leaves the owner unnamed. */
        private static RecipientDescriptor paperInvoiceOwner(Long ownerUserId, String ownerName) {
            String name = ownerName == null ? "" : ownerName.trim();
            return new RecipientDescriptor(
                    ownerUserId == null ? PAPER_INVOICE_OWNER_KEY : PAPER_INVOICE_OWNER_KEY + ":" + ownerUserId,
                    (name.isBlank() ? "Владелец" : "Владелец · " + name) + PAPER_INVOICE_LABEL_SUFFIX,
                    ContractorCashDestinationKind.OWNER,
                    ContractorRecipientType.OWNER,
                    null,
                    null,
                    null,
                    null,
                    true
            );
        }

        private static RecipientDescriptor legacy() {
            return new RecipientDescriptor(
                    LEGACY_UNKNOWN_KEY,
                    LEGACY_UNKNOWN_LABEL,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    false
            );
        }
    }

    private static final class RecipientAccumulator {
        private final RecipientDescriptor descriptor;
        private final Set<SourceKey> sources = new HashSet<>();
        private long amountKopecks;
        private LocalDateTime firstConfirmedAt;
        private LocalDateTime lastConfirmedAt;

        private RecipientAccumulator(RecipientDescriptor descriptor) {
            this.descriptor = descriptor;
        }

        private void add(SourceKey source, long amount, LocalDateTime effectiveAt) {
            sources.add(source);
            amountKopecks = Math.addExact(amountKopecks, amount);
            if (effectiveAt != null
                    && (firstConfirmedAt == null || effectiveAt.isBefore(firstConfirmedAt))) {
                firstConfirmedAt = effectiveAt;
            }
            if (effectiveAt != null
                    && (lastConfirmedAt == null || effectiveAt.isAfter(lastConfirmedAt))) {
                lastConfirmedAt = effectiveAt;
            }
        }

        private ManualPaymentRecipientMonthlySummaryItem toItem() {
            return new ManualPaymentRecipientMonthlySummaryItem(
                    descriptor.label(),
                    "",
                    "",
                    "",
                    "",
                    null,
                    null,
                    descriptor.key(),
                    descriptor.label(),
                    descriptor.destinationKind(),
                    descriptor.recipientType(),
                    descriptor.recipientProfileId(),
                    descriptor.taskId(),
                    descriptor.taskGeneration(),
                    descriptor.taskTargetKind(),
                    descriptor.attributionKnown(),
                    sources.size(),
                    amountKopecks,
                    firstConfirmedAt,
                    lastConfirmedAt
            );
        }
    }
}
