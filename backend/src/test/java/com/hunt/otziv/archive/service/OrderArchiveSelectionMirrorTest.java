package com.hunt.otziv.archive.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.hunt.otziv.archive.repository.OrderArchiveDryRunRepository;
import com.hunt.otziv.contractor_payments.model.ContractorAllocationMode;
import com.hunt.otziv.contractor_payments.model.ContractorAllocationStatus;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The order archive selects its candidates with copies of fences that PaymentLinkArchiveService and the live run
 * enforce later. A clause missing from the copy does not keep one order live, it rolls the whole nightly batch back,
 * every night: that is how the archive stopped from 23.11.2026, and a frozen-recipient clause missing from the copy
 * would have stopped it again from about 7.12.2026. These guards make a drifted copy fail a test instead.
 */
class OrderArchiveSelectionMirrorTest {

    private static final String PAYMENT_LINK_REPOSITORY = "com.hunt.otziv.payments.repository.PaymentLinkArchiveRepository";

    @Test
    void orderSelectionCopiesThePaymentLinkStateFenceExactly() throws Exception {
        String copy = constant(OrderArchiveDryRunRepository.class, "PAYMENT_LINK_STATE_BLOCKER_SQL");
        String original = constant(Class.forName(PAYMENT_LINK_REPOSITORY), "ARCHIVE_STATE_BLOCKER_SQL");

        assertThat(normalized(copy)).isEqualTo(normalized(original));
        assertThat(copy).contains("pl.manual_actual_recipient_frozen_at IS NOT NULL")
                .contains("pl.paper_bank_document_id IS NOT NULL");
    }

    @Test
    void everySelectionAllocationListEqualsTheArchiveSafeStatusesOfTheLiveRun() throws Exception {
        Set<String> safe = OrderArchiveDryRunService.ARCHIVE_SAFE_ALLOCATION_STATUSES.stream()
                .map(Enum::name)
                .collect(Collectors.toCollection(TreeSet::new));
        List<String> fences = List.of(
                constant(OrderArchiveDryRunRepository.class, "PAYMENT_LINK_CONTRACTOR_HOLD_SQL"),
                constant(OrderArchiveDryRunRepository.class, "COMMON_INVOICE_CONTRACTOR_HOLD_SQL"),
                // The payment-link final fence that the run asserts after copying the orders.
                constant(Class.forName(PAYMENT_LINK_REPOSITORY), "CONTRACTOR_ARCHIVE_SELECTION_BLOCKER_SQL")
        );
        for (String fence : fences) {
            List<Set<String>> lists = statusNotInLists(fence);
            assertThat(lists).isNotEmpty();
            for (Set<String> list : lists) {
                assertThat(list).isEqualTo(safe);
            }
        }
        // Every status is either archive-safe or deliberately held; nothing is unknown to the enum.
        Set<String> all = Arrays.stream(ContractorAllocationStatus.values()).map(Enum::name).collect(Collectors.toSet());
        assertThat(all).containsAll(safe);
    }

    @Test
    void everySelectionModeListAcceptsEveryRoutingMode() throws Exception {
        for (String name : List.of("PAYMENT_LINK_CONTRACTOR_HOLD_SQL", "COMMON_INVOICE_CONTRACTOR_HOLD_SQL")) {
            String fence = constant(OrderArchiveDryRunRepository.class, name).replaceAll("\\s+", " ");
            Matcher modes = Pattern.compile("\\.mode IN \\(([^)]*)\\)").matcher(fence);
            int lists = 0;
            while (modes.find()) {
                lists++;
                for (ContractorAllocationMode mode : ContractorAllocationMode.values()) {
                    assertThat(modes.group(1)).as(name).contains("'" + mode.name() + "'");
                }
            }
            assertThat(lists).as(name).isGreaterThanOrEqualTo(2);
        }
    }

    private static List<Set<String>> statusNotInLists(String sql) {
        Matcher matcher = Pattern.compile("\\.status NOT IN \\(([^)]*)\\)").matcher(sql.replaceAll("\\s+", " "));
        List<Set<String>> lists = new ArrayList<>();
        while (matcher.find()) {
            Set<String> values = new TreeSet<>();
            Matcher literal = Pattern.compile("'([A-Z_]+)'").matcher(matcher.group(1));
            while (literal.find()) {
                values.add(literal.group(1));
            }
            lists.add(values);
        }
        return lists;
    }

    private static String normalized(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    private static String constant(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return (String) field.get(null);
    }
}
