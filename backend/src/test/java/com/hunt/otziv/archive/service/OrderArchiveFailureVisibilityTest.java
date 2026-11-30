package com.hunt.otziv.archive.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hunt.otziv.archive.dto.ArchiveCandidateCounts;
import com.hunt.otziv.archive.repository.OrderArchiveDryRunRepository;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.payments.service.PaymentLinkArchiveService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * The nightly order archive stopped silently twice (08.10-04.11 and 23.11-30.11.2026): a failed run left one log
 * line, named no source and could not be repeated the same night even after a fix was deployed.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderArchiveFailureVisibilityTest {

    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z"); // 08:00 in Irkutsk
    private static final String RUN_KEY = "2026-12-01 04:15 Asia/Irkutsk";

    @Mock
    private OrderArchiveDryRunRepository repository;

    @Mock
    private AppSettingService settings;

    @Mock
    private PaymentLinkArchiveService paymentLinkArchiveService;

    private OrderArchiveDryRunService service(String runMode) {
        when(settings.getString(AppSettingService.ARCHIVE_ORDERS_RUN_MODE, "dry-run")).thenReturn(runMode);
        when(settings.getBoolean(eq(AppSettingService.ARCHIVE_ORDERS_APPLY_ENABLED), anyBoolean())).thenReturn(true);
        when(settings.getString(eq(AppSettingService.ARCHIVE_ORDERS_REASON), anyString()))
                .thenReturn("scheduled-orders-retention-live");
        when(settings.getInt(eq(AppSettingService.ARCHIVE_ORDERS_RETENTION_DAYS), anyInt())).thenReturn(90);
        OrderArchiveDryRunService service = new OrderArchiveDryRunService(
                repository, settings, paymentLinkArchiveService, Clock.fixed(NOW, ZoneId.of("Asia/Irkutsk")));
        service.setApplyEnabled(true);
        service.setDefaultBatchLimit(99);
        service.setMaxBatchLimit(5000);
        return service;
    }

    private void retryState(String value) {
        when(settings.getString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE, "")).thenReturn(value);
    }

    @Test
    void heldBackOrdersAreNamedInTheJournalOfTheRun() {
        OrderArchiveDryRunService service = service("live");
        LocalDate cutoff = LocalDate.of(2026, 9, 2);
        ArchiveCandidateCounts counts = new ArchiveCandidateCounts(2, 0, 0, 0, 0, 0, 0);
        when(repository.tryAcquireArchiveLock("otziv.order-archive", 0)).thenReturn(true);
        when(repository.countHeldBackOrders(cutoff)).thenReturn(2L);
        when(repository.findHeldBackOrderIds(cutoff, 10)).thenReturn(List.of(25326L, 26061L));
        when(repository.countPreparedCandidates()).thenReturn(counts);
        when(repository.lockPreparedCandidateOrders()).thenReturn(2);
        when(repository.insertStartedArchiveBatch(any(), any(), anyInt(), eq(counts), anyString())).thenReturn(5L);
        when(repository.countArchivedPreparedCandidates()).thenReturn(counts);
        when(repository.deletePreparedCandidatesFromLive()).thenReturn(counts);

        service.runArchive(null, null, "nightly", true);

        verify(repository).insertStartedArchiveBatch(any(), eq("nightly"), eq(90), eq(counts),
                contains("; heldBackOrders=2; heldBackSample=25326,26061"));
        verify(repository).completeArchiveBatch(eq(5L), any(), eq(counts), eq(counts),
                contains("; heldBackOrders=2; heldBackSample=25326,26061"));
    }

    @Test
    void aRunWithNothingHeldBackSaysSo() {
        OrderArchiveDryRunService service = service("live");
        ArchiveCandidateCounts counts = new ArchiveCandidateCounts(0, 0, 0, 0, 0, 0, 0);
        when(repository.tryAcquireArchiveLock("otziv.order-archive", 0)).thenReturn(true);
        when(repository.countPreparedCandidates()).thenReturn(counts);
        when(repository.insertStartedArchiveBatch(any(), any(), anyInt(), eq(counts), anyString())).thenReturn(6L);
        when(repository.countArchivedPreparedCandidates()).thenReturn(counts);
        when(repository.deletePreparedCandidatesFromLive()).thenReturn(counts);

        service.runArchive(null, null, "nightly", true);

        verify(repository).completeArchiveBatch(eq(6L), any(), eq(counts), eq(counts), contains("; heldBackOrders=0"));
        verify(repository, never()).findHeldBackOrderIds(any(), anyInt());
        assertEquals(0.0, OrderArchiveHealthMetrics.heldBack("archive completed; heldBackOrders=0; deleted=x"));
    }

    @Test
    void routeFenceNamesTheSourcesThatChangedAfterTheSelection() {
        OrderArchiveDryRunService service = service("live");
        prepareLockedCandidates();
        when(repository.hasPreparedCandidateUnmaterializedShadowRoutes()).thenReturn(true);
        when(repository.findPreparedCandidateUnmaterializedRouteSources(20))
                .thenReturn(List.of("common invoice 45", "payment link 7"));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> service.runArchive(null, null, "nightly", true));

        assertEquals("Order archive blocked: the payment route decision (SHADOW or LIVE) is missing for "
                + "[common invoice 45, payment link 7]", failure.getMessage());
        verify(repository, never()).insertStartedArchiveBatch(any(), any(), anyInt(), any(), any());
    }

    @Test
    void manualEvidenceFenceNamesTheEvidenceRows() {
        OrderArchiveDryRunService service = service("live");
        prepareLockedCandidates();
        when(repository.hasPreparedCandidateUnrecordedContractorManualEvidence()).thenReturn(true);
        when(repository.findPreparedCandidateUnrecordedManualEvidenceIds(20)).thenReturn(List.of(6932L));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> service.runArchive(null, null, "nightly", true));

        assertTrue(failure.getMessage().endsWith("evidence payment links [6932]"), failure.getMessage());
    }

    @Test
    void aFailedLiveRunLeavesAFailedRowAndAllowsARetry() {
        OrderArchiveDryRunService service = service("live");
        retryState("2026-11-30 04:15 Asia/Irkutsk|1|0");

        service.recordScheduledArchiveFailure(RUN_KEY, NOW.minus(Duration.ofMinutes(2)),
                new IllegalStateException("Order archive blocked: payment links [7410]"));

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(repository).insertFailedArchiveBatch(
                eq(LocalDateTime.of(2026, 12, 1, 7, 58)),
                eq(LocalDateTime.of(2026, 12, 1, 8, 0)),
                eq("scheduled-orders-retention-live"),
                eq(90),
                message.capture());
        assertEquals("scheduled run " + RUN_KEY + ", attempt 1 of 3 failed: "
                + "Order archive blocked: payment links [7410]", message.getValue());
        verify(settings).setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                RUN_KEY + "|1|" + NOW.getEpochSecond() + "|" + NOW.minus(Duration.ofMinutes(2)).getEpochSecond());
    }

    @Test
    void aFailedRetryKeepsItsAttemptNumber() {
        OrderArchiveDryRunService service = service("live");
        long attemptStarted = NOW.minus(Duration.ofMinutes(3)).getEpochSecond();
        retryState(RUN_KEY + "|2|0|" + attemptStarted);

        service.recordScheduledArchiveFailure(RUN_KEY, NOW, new IllegalStateException("still blocked"));

        verify(repository).insertFailedArchiveBatch(any(), any(), any(), anyInt(), contains("attempt 2 of 3"));
        verify(settings).setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                RUN_KEY + "|2|" + NOW.getEpochSecond() + "|" + attemptStarted);
    }

    @Test
    void aDryRunOrABusyLockLeavesNoFailedRow() {
        service("dry-run").recordScheduledArchiveFailure(RUN_KEY, NOW, new IllegalStateException("boom"));
        verify(repository, never()).insertFailedArchiveBatch(any(), any(), any(), anyInt(), any());

        OrderArchiveDryRunService live = service("live");
        when(repository.tryAcquireArchiveLock("otziv.order-archive", 0)).thenReturn(false);
        IllegalStateException busy = assertThrows(IllegalStateException.class,
                () -> live.runArchive(null, null, "nightly", true));
        assertEquals("Order archive is already running", busy.getMessage());
        live.recordScheduledArchiveFailure(RUN_KEY, NOW, busy);
        verify(repository, never()).insertFailedArchiveBatch(any(), any(), any(), anyInt(), any());
        verify(settings, org.mockito.Mockito.times(2)).setString(eq(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE),
                anyString());
    }

    @Test
    void foreignExceptionTextStaysInTheApplicationLog() {
        assertEquals("DataIntegrityViolationException (details in the application log)",
                OrderArchiveDryRunService.failureSummary(
                        new DataIntegrityViolationException("Duplicate entry '+79990000000' for key 'phone'")));
        assertEquals("Archive copy verification failed: selected=1, archived=0",
                OrderArchiveDryRunService.failureSummary(
                        new IllegalStateException("Archive copy verification failed: selected=1, archived=0")));
    }

    @Test
    void aRetryWaitsAnHourUnlessTheApplicationRestartedSinceTheFailure() {
        OrderArchiveDryRunService service = service("live");
        long failedAt = NOW.minus(Duration.ofMinutes(30)).getEpochSecond();
        retryState(RUN_KEY + "|1|" + failedAt);

        Instant startedBeforeFailure = NOW.minus(Duration.ofHours(5));
        assertFalse(service.claimScheduledArchiveRetry(RUN_KEY, startedBeforeFailure));
        verify(settings, never()).setString(eq(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE), anyString());

        // 30.11.2026: the fix was deployed 22 minutes after the failed run; the new process may repeat it at once.
        Instant restartedAfterFailure = NOW.minus(Duration.ofMinutes(5));
        assertTrue(service.claimScheduledArchiveRetry(RUN_KEY, restartedAfterFailure));
        verify(settings).setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                RUN_KEY + "|2|0|" + NOW.getEpochSecond());
    }

    @Test
    void aRetryIsAllowedAnHourAfterTheFailure() {
        OrderArchiveDryRunService service = service("live");
        retryState(RUN_KEY + "|2|" + NOW.minus(Duration.ofMinutes(61)).getEpochSecond());

        assertTrue(service.claimScheduledArchiveRetry(RUN_KEY, NOW.minus(Duration.ofHours(5))));
        verify(settings).setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                RUN_KEY + "|3|0|" + NOW.getEpochSecond());
    }

    @Test
    void noRetryAfterThreeAttemptsForAnotherRunKeyOrWhileAnAttemptIsUnderway() {
        OrderArchiveDryRunService service = service("live");
        Instant restarted = NOW.minus(Duration.ofMinutes(1));
        long failedAt = NOW.minus(Duration.ofHours(2)).getEpochSecond();

        retryState(RUN_KEY + "|3|" + failedAt);
        assertFalse(service.claimScheduledArchiveRetry(RUN_KEY, restarted));
        retryState("2026-11-30 04:15 Asia/Irkutsk|1|" + failedAt);
        assertFalse(service.claimScheduledArchiveRetry(RUN_KEY, restarted));
        retryState(RUN_KEY + "|2|0");
        assertFalse(service.claimScheduledArchiveRetry(RUN_KEY, restarted));
        retryState("garbage");
        assertFalse(service.claimScheduledArchiveRetry(RUN_KEY, restarted));
        verify(settings, never()).setString(eq(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE), anyString());
    }

    @Test
    void theFirstAttemptIsStampedWhenItsRunKeyIsClaimed() {
        OrderArchiveDryRunService service = service("live");
        when(settings.getString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_LAST_RUN_KEY, ""))
                .thenReturn("2026-11-30 04:15 Asia/Irkutsk");

        assertTrue(service.claimScheduledArchiveRun(RUN_KEY));

        verify(settings).setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_LAST_RUN_KEY, RUN_KEY);
        verify(settings).setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                RUN_KEY + "|1|0|" + NOW.getEpochSecond());
    }

    /** A deploy or crash that kills the run before its outcome is written: the newer process repeats it. */
    @Test
    void anAttemptCutOffByARestartIsRepeatedByTheNewerProcessOnly() {
        OrderArchiveDryRunService service = service("live");
        long attemptStarted = NOW.minus(Duration.ofMinutes(10)).getEpochSecond();
        retryState(RUN_KEY + "|1|0|" + attemptStarted);

        // The same process: the attempt may still be running.
        assertFalse(service.claimScheduledArchiveRetry(RUN_KEY, NOW.minus(Duration.ofHours(5))));
        // A newer process: the attempt died with the old one.
        assertTrue(service.claimScheduledArchiveRetry(RUN_KEY, NOW.minus(Duration.ofMinutes(2))));
        verify(settings).setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                RUN_KEY + "|2|0|" + NOW.getEpochSecond());
    }

    @Test
    void aCompletedRunIsNeverRepeated() {
        OrderArchiveDryRunService service = service("live");
        long attemptStarted = NOW.minus(Duration.ofMinutes(10)).getEpochSecond();
        retryState(RUN_KEY + "|2|0|" + attemptStarted);

        service.recordScheduledArchiveSuccess(RUN_KEY);

        verify(settings).setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                RUN_KEY + "|2|-1|" + attemptStarted);
        retryState(RUN_KEY + "|2|-1|" + attemptStarted);
        assertFalse(service.claimScheduledArchiveRetry(RUN_KEY, NOW.minus(Duration.ofMinutes(1))));
    }

    @Test
    void aJournalThatCannotBeWrittenStillKeepsTheRetry() {
        OrderArchiveDryRunService service = service("live");
        retryState("");
        when(repository.insertFailedArchiveBatch(any(), any(), any(), anyInt(), anyString()))
                .thenThrow(new org.springframework.dao.QueryTimeoutException("journal locked"));

        service.recordScheduledArchiveFailure(RUN_KEY, NOW, new IllegalStateException("boom"));

        verify(settings).setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                RUN_KEY + "|1|" + NOW.getEpochSecond() + "|" + NOW.getEpochSecond());
    }

    @Test
    void preflightFailureNamesTheAllocation() {
        com.hunt.otziv.contractor_payments.service.ContractorPaymentShadowService shadow =
                org.mockito.Mockito.mock(com.hunt.otziv.contractor_payments.service.ContractorPaymentShadowService.class);
        service("live"); // stubs the live runtime settings on the shared settings mock
        OrderArchiveDryRunService service = new OrderArchiveDryRunService(repository, settings, paymentLinkArchiveService,
                null, null, shadow, Clock.fixed(NOW, ZoneId.of("Asia/Irkutsk")));
        service.setApplyEnabled(true);
        ArchiveCandidateCounts counts = new ArchiveCandidateCounts(1, 0, 0, 0, 0, 0, 0);
        when(repository.tryAcquireArchiveLock("otziv.order-archive", 0)).thenReturn(true);
        when(repository.countPreparedCandidates()).thenReturn(counts);
        when(repository.findPreparedCandidateContractorAllocationIds()).thenReturn(List.of(3244L));
        when(shadow.reconcileAllocationId(3244L)).thenThrow(new IllegalArgumentException("ledger mismatch"));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> service.runArchive(null, null, "nightly", true));

        assertEquals("Order archive preflight could not reconcile contractor payment allocation 3244: "
                + "IllegalArgumentException", failure.getMessage());
    }

    private void prepareLockedCandidates() {
        ArchiveCandidateCounts counts = new ArchiveCandidateCounts(1, 0, 0, 0, 0, 0, 0);
        when(repository.tryAcquireArchiveLock("otziv.order-archive", 0)).thenReturn(true);
        when(repository.countPreparedCandidates()).thenReturn(counts);
        when(repository.lockPreparedCandidateOrders()).thenReturn(1);
    }
}
