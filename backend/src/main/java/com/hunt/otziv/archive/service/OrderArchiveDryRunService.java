package com.hunt.otziv.archive.service;

import com.hunt.otziv.archive.dto.ArchiveBatchDetails;
import com.hunt.otziv.archive.dto.ArchiveBatchSummary;
import com.hunt.otziv.archive.dto.ArchiveCandidateCounts;
import com.hunt.otziv.archive.dto.ArchiveCandidatesPreview;
import com.hunt.otziv.archive.dto.ArchiveDryRunResult;
import com.hunt.otziv.archive.dto.ArchiveLockStatus;
import com.hunt.otziv.archive.dto.ArchiveOrdersSettingsRequest;
import com.hunt.otziv.archive.dto.ArchiveOrdersSettingsResponse;
import com.hunt.otziv.archive.dto.ArchiveRunResult;
import com.hunt.otziv.archive.repository.OrderArchiveDryRunRepository;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.contractor_payments.service.ContractorRewardLedgerService;
import com.hunt.otziv.contractor_payments.model.ContractorAllocationStatus;
import com.hunt.otziv.contractor_payments.model.ContractorPaymentAllocation;
import com.hunt.otziv.contractor_payments.service.ContractorPaymentShadowService;
import com.hunt.otziv.payments.service.PaymentLinkArchiveService;
import com.hunt.otziv.z_zp.model.Zp;
import com.hunt.otziv.z_zp.repository.ZpRepository;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Slf4j
@Service
public class OrderArchiveDryRunService {

    private static final String ARCHIVE_LOCK_NAME = "otziv.order-archive";
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Irkutsk");
    private static final String RUN_MODE_DRY_RUN = "dry-run";
    private static final String RUN_MODE_LIVE = "live";
    private static final String DEFAULT_REASON = "scheduled-orders-retention-dry-run";
    private static final String DEFAULT_SCHEDULE_CRON = "0 15 4 * * *";
    private static final DateTimeFormatter SCHEDULE_TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter LENIENT_SCHEDULE_TIME_FORMATTER = DateTimeFormatter.ofPattern("H:mm");
    static final int SCHEDULED_ATTEMPTS = 3;
    static final Duration SCHEDULED_RETRY_DELAY = Duration.ofHours(1);
    /** Parsed by OrderArchiveHealthMetrics from the message of the last completed live batch. */
    static final String HELD_BACK_ORDERS_KEY = "heldBackOrders";
    private static final int HELD_BACK_SAMPLE = 10;
    private static final int BLOCKER_IDS_IN_MESSAGE = 20;
    // The selection of OrderArchiveDryRunRepository holds back any latest allocation outside this list; a test keeps
    // the SQL list and this set equal.
    static final Set<ContractorAllocationStatus> ARCHIVE_SAFE_ALLOCATION_STATUSES = EnumSet.of(
            ContractorAllocationStatus.CONFIRMED,
            ContractorAllocationStatus.SIMULATED_PAID,
            ContractorAllocationStatus.LATE_PAYMENT_AFTER_RELEASE,
            ContractorAllocationStatus.OWNER_FALLBACK,
            ContractorAllocationStatus.RELEASED_UNPAID,
            ContractorAllocationStatus.EXPIRED,
            ContractorAllocationStatus.CANCELED,
            ContractorAllocationStatus.RETURNED,
            ContractorAllocationStatus.PARTIALLY_RETURNED
    );

    private final OrderArchiveDryRunRepository repository;
    private final AppSettingService appSettingService;
    private final PaymentLinkArchiveService paymentLinkArchiveService;
    private final ZpRepository zpRepository;
    private final ContractorRewardLedgerService contractorRewardLedgerService;
    private final ContractorPaymentShadowService contractorPaymentShadowService;
    private final Clock clock;

    @Value("${otziv.archive.orders.retention-days:90}")
    private int defaultRetentionDays;

    @Value("${otziv.board.live-slice.retention-days:90}")
    private int boardLiveSliceRetentionDays;

    @Value("${otziv.archive.orders.batch-size:500}")
    private int defaultBatchLimit;

    @Value("${otziv.archive.orders.max-batch-size:5000}")
    private int maxBatchLimit;

    @Value("${otziv.archive.orders.apply-enabled:false}")
    private boolean defaultApplyEnabled;

    @Value("${otziv.archive.orders.schedule.enabled:false}")
    private boolean defaultScheduleWorkerEnabled;

    @Value("${otziv.archive.orders.schedule.cron:" + DEFAULT_SCHEDULE_CRON + "}")
    private String defaultScheduleCron;

    @Value("${otziv.archive.orders.schedule.zone:Asia/Irkutsk}")
    private String defaultScheduleZone;

    @Autowired
    public OrderArchiveDryRunService(
            OrderArchiveDryRunRepository repository,
            AppSettingService appSettingService,
            PaymentLinkArchiveService paymentLinkArchiveService,
            ZpRepository zpRepository,
            ContractorRewardLedgerService contractorRewardLedgerService,
            ContractorPaymentShadowService contractorPaymentShadowService
    ) {
        this(
                repository,
                appSettingService,
                paymentLinkArchiveService,
                zpRepository,
                contractorRewardLedgerService,
                contractorPaymentShadowService,
                Clock.system(DEFAULT_ZONE)
        );
    }

    OrderArchiveDryRunService(OrderArchiveDryRunRepository repository, Clock clock) {
        this(repository, null, null, null, null, null, clock);
    }

    OrderArchiveDryRunService(OrderArchiveDryRunRepository repository, AppSettingService appSettingService, Clock clock) {
        this(repository, appSettingService, null, null, null, null, clock);
    }

    OrderArchiveDryRunService(
            OrderArchiveDryRunRepository repository,
            AppSettingService appSettingService,
            PaymentLinkArchiveService paymentLinkArchiveService,
            Clock clock
    ) {
        this(repository, appSettingService, paymentLinkArchiveService, null, null, null, clock);
    }

    OrderArchiveDryRunService(
            OrderArchiveDryRunRepository repository,
            AppSettingService appSettingService,
            PaymentLinkArchiveService paymentLinkArchiveService,
            ZpRepository zpRepository,
            ContractorRewardLedgerService contractorRewardLedgerService,
            ContractorPaymentShadowService contractorPaymentShadowService,
            Clock clock
    ) {
        this.repository = repository;
        this.appSettingService = appSettingService;
        this.paymentLinkArchiveService = paymentLinkArchiveService;
        this.zpRepository = zpRepository;
        this.contractorRewardLedgerService = contractorRewardLedgerService;
        this.contractorPaymentShadowService = contractorPaymentShadowService;
        this.clock = clock;
    }

    @Transactional
    public ArchiveDryRunResult runDryRun(Integer retentionDays, Integer batchLimit, String reason) {
        acquireArchiveLock();
        try {
            return runDryRunLocked(retentionDays, batchLimit, reason);
        } finally {
            repository.releaseArchiveLock(ARCHIVE_LOCK_NAME);
        }
    }

    private ArchiveDryRunResult runDryRunLocked(Integer retentionDays, Integer batchLimit, String reason) {
        int resolvedRetentionDays = positiveOrDefault(retentionDays, defaultRetentionDays, 90);
        int resolvedBatchLimit = batchLimit(batchLimit);
        LocalDate today = LocalDate.now(clock);
        LocalDate cutoffDate = today.minusDays(resolvedRetentionDays);
        LocalDate currentMonthStart = today.withDayOfMonth(1);
        LocalDateTime startedAt = LocalDateTime.now(clock);

        long eligibleOrders = repository.countEligibleOrders(cutoffDate);
        repository.prepareCandidateOrders(cutoffDate, resolvedBatchLimit);
        ArchiveCandidateCounts selected = repository.countPreparedCandidates();
        long missingClosedAnalyticsMonths =
                repository.countMissingClosedAnalyticsMonthsForPreparedCandidates(currentMonthStart);

        String archiveReason = normalizeReason(reason);
        String message = "dry-run only"
                + "; cutoffDate=" + cutoffDate
                + "; batchLimit=" + resolvedBatchLimit
                + "; missingClosedAnalyticsMonths=" + missingClosedAnalyticsMonths
                + heldBackMessage(cutoffDate);
        Long batchId = repository.insertDryRunBatch(
                startedAt,
                LocalDateTime.now(clock),
                archiveReason,
                resolvedRetentionDays,
                eligibleOrders,
                selected,
                message
        );

        ArchiveDryRunResult result = new ArchiveDryRunResult(
                batchId,
                true,
                cutoffDate,
                resolvedRetentionDays,
                resolvedBatchLimit,
                eligibleOrders,
                selected,
                missingClosedAnalyticsMonths,
                message + "; eligibleOrders=" + eligibleOrders
        );
        log.info("Order archive dry-run completed: {}", result);
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ArchiveRunResult runArchive(Integer retentionDays, Integer batchLimit, String reason, boolean confirm) {
        if (!confirm) {
            throw new IllegalArgumentException("Archive run requires confirm=true");
        }
        if (!runtimeSettings().applyEnabled()) {
            throw new IllegalStateException("Order archive apply is disabled");
        }

        acquireArchiveLock();
        try {
            return runArchiveLocked(retentionDays, batchLimit, reason);
        } finally {
            repository.releaseArchiveLock(ARCHIVE_LOCK_NAME);
        }
    }

    private ArchiveRunResult runArchiveLocked(Integer retentionDays, Integer batchLimit, String reason) {
        int resolvedRetentionDays = positiveOrDefault(retentionDays, defaultRetentionDays, 90);
        int resolvedBatchLimit = batchLimit(batchLimit);
        LocalDate today = LocalDate.now(clock);
        LocalDate cutoffDate = today.minusDays(resolvedRetentionDays);
        LocalDate currentMonthStart = today.withDayOfMonth(1);
        LocalDateTime startedAt = LocalDateTime.now(clock);
        String archiveReason = normalizeReason(reason);

        long eligibleOrders = repository.countEligibleOrders(cutoffDate);
        String heldBack = heldBackMessage(cutoffDate);
        repository.prepareCandidateOrders(cutoffDate, resolvedBatchLimit);
        ArchiveCandidateCounts selected = repository.countPreparedCandidates();
        long missingClosedAnalyticsMonths = repository.countMissingClosedAnalyticsMonthsForPreparedCandidates(currentMonthStart);
        if (missingClosedAnalyticsMonths > 0) {
            throw new IllegalStateException("Closed analytics months are missing for selected archive candidates");
        }
        List<Long> contractorAllocationIds = preparedContractorAllocationIds();
        preflightPreparedContractorAllocations(contractorAllocationIds);
        int lockedOrders = repository.lockPreparedCandidateOrders();
        if (lockedOrders != selected.orders()) {
            throw new IllegalStateException(
                    "Order archive lock verification failed: selected="
                            + selected.orders() + ", locked=" + lockedOrders
            );
        }
        int selectedCommonInvoices = repository.countPreparedCandidateCommonInvoices();
        int lockedCommonInvoices = repository.lockPreparedCandidateCommonInvoices();
        if (lockedCommonInvoices != selectedCommonInvoices) {
            throw new IllegalStateException(
                    "Order archive invoice lock verification failed: selected="
                            + selectedCommonInvoices + ", locked=" + lockedCommonInvoices
            );
        }
        if (repository.hasPreparedCandidateEligibilityDrift(cutoffDate)) {
            throw new IllegalStateException(
                    "Order archive candidates changed while locks were acquired; retry with a fresh selection"
            );
        }
        // The selection leaves sources in these states live, so the two fences below fire only when a source changed
        // between the selection and the locks; the next run selects without it.
        if (repository.hasPreparedCandidateUnmaterializedShadowRoutes()) {
            throw new IllegalStateException(
                    "Order archive blocked: the payment route decision (SHADOW or LIVE) is missing for "
                            + repository.findPreparedCandidateUnmaterializedRouteSources(BLOCKER_IDS_IN_MESSAGE)
            );
        }
        if (repository.hasPreparedCandidateUnrecordedContractorManualEvidence()) {
            throw new IllegalStateException(
                    "Order archive blocked: manual payment evidence is still waiting for contractor accounting; "
                            + "evidence payment links "
                            + repository.findPreparedCandidateUnrecordedManualEvidenceIds(BLOCKER_IDS_IN_MESSAGE)
            );
        }

        // A backfill may have committed while source locks were being
        // acquired. Re-read under the locks so its new allocation cannot be
        // omitted from the strict archive reconciliation pass.
        List<Long> lockedContractorAllocationIds = preparedContractorAllocationIds();
        reconcilePreparedContractorAllocations(lockedContractorAllocationIds);
        synchronizePreparedContractorRewards();

        Long batchId = repository.insertStartedArchiveBatch(
                startedAt,
                archiveReason,
                resolvedRetentionDays,
                selected,
                "archive started; cutoffDate=" + cutoffDate + "; batchLimit=" + resolvedBatchLimit + heldBack
        );

        repository.copyPreparedCandidatesToArchive(batchId, LocalDateTime.now(clock), archiveReason);
        ArchiveCandidateCounts archived = repository.countArchivedPreparedCandidates();
        verifyArchiveComplete(selected, archived);
        requirePaymentLinkArchiveService().archiveForPreparedOrderArchiveCandidates(batchId);
        repository.bindPreparedContractorRewardsToArchive();
        ArchiveCandidateCounts deleted = repository.deletePreparedCandidatesFromLive();
        verifyDeleteComplete(selected, deleted);

        String message = "archive completed"
                + "; cutoffDate=" + cutoffDate
                + "; batchLimit=" + resolvedBatchLimit
                + "; eligibleOrders=" + eligibleOrders
                + heldBack;
        repository.completeArchiveBatch(batchId, LocalDateTime.now(clock), archived, deleted, message);

        ArchiveRunResult result = new ArchiveRunResult(
                batchId,
                false,
                cutoffDate,
                resolvedRetentionDays,
                resolvedBatchLimit,
                eligibleOrders,
                selected,
                archived,
                deleted,
                missingClosedAnalyticsMonths,
                message
        );
        log.warn("Order archive live run completed: {}", result);
        return result;
    }

    private void synchronizePreparedContractorRewards() {
        if (zpRepository == null || contractorRewardLedgerService == null) {
            // Only legacy unit-test constructors omit production collaborators.
            return;
        }
        List<Long> rewardIds = repository.findPreparedCandidateContractorRewardIds();
        if (rewardIds.isEmpty()) {
            return;
        }
        List<Zp> rewards = new ArrayList<>(rewardIds.size());
        zpRepository.findAllById(rewardIds).forEach(rewards::add);
        if (rewards.size() != rewardIds.size()) {
            throw new IllegalStateException(
                    "Contractor reward archive guard could not lock every selected source"
            );
        }
        // Fail hard before archive copy/delete. Once zp is moved to archive_zp,
        // the live repair queue can no longer reconstruct an unsynced source.
        contractorRewardLedgerService.synchronizeSources(rewards);
    }

    private List<Long> preparedContractorAllocationIds() {
        if (contractorPaymentShadowService == null) {
            // Only legacy unit-test constructors omit production collaborators.
            return List.of();
        }
        return repository.findPreparedCandidateContractorAllocationIds();
    }

    /**
     * Commits newly discovered confirmation/return facts before the archive
     * transaction can intentionally roll back on an unsafe state. The strict
     * pass below still runs under source locks to close the race between this
     * preflight and archive copy/delete.
     */
    private void preflightPreparedContractorAllocations(List<Long> allocationIds) {
        if (contractorPaymentShadowService == null) {
            return;
        }
        for (Long allocationId : allocationIds) {
            ContractorPaymentAllocation reconciled;
            try {
                reconciled = contractorPaymentShadowService.reconcileAllocationId(allocationId);
            } catch (RuntimeException failure) {
                // Name the allocation in the FAILED journal row; the cause stays in the application log.
                throw new IllegalStateException(
                        "Order archive preflight could not reconcile contractor payment allocation "
                                + allocationId + ": " + failure.getClass().getSimpleName(),
                        failure
                );
            }
            if (reconciled == null) {
                throw new IllegalStateException(
                        "Order archive preflight could not reconcile contractor payment allocation "
                                + allocationId
                );
            }
        }
    }

    private void reconcilePreparedContractorAllocations(List<Long> allocationIds) {
        if (contractorPaymentShadowService == null) {
            return;
        }
        for (Long allocationId : allocationIds) {
            ContractorPaymentAllocation reconciled =
                    contractorPaymentShadowService.reconcileAllocationForArchive(allocationId);
            if (reconciled == null
                    || reconciled.isNeedsReturnAmount()
                    || !ARCHIVE_SAFE_ALLOCATION_STATUSES.contains(reconciled.getStatus())) {
                throw new IllegalStateException(
                        "Order archive blocked: contractor payment allocation " + allocationId
                                + " still requires reconciliation"
                );
            }
        }
    }

    @Transactional(readOnly = true)
    public List<ArchiveBatchSummary> latestBatches(Integer limit) {
        int resolvedLimit = Math.min(Math.max(positiveOrDefault(limit, 20, 20), 1), 100);
        return repository.findLatestBatches(resolvedLimit);
    }

    @Transactional(readOnly = true)
    public ArchiveBatchDetails batchDetails(Long batchId) {
        if (batchId == null || batchId <= 0) {
            throw new IllegalArgumentException("Archive batch id is required");
        }
        ArchiveBatchSummary summary = repository.findBatch(batchId);
        ArchiveCandidateCounts totals = new ArchiveCandidateCounts(
                summary.ordersArchived(),
                summary.orderDetailsArchived(),
                summary.reviewsArchived(),
                summary.badReviewTasksArchived(),
                summary.nextOrderRequestsArchived(),
                summary.zpArchived(),
                summary.paymentCheckArchived()
        );
        return new ArchiveBatchDetails(
                summary,
                totals,
                summary.dryRun() ? List.of() : repository.findArchivedOrdersByBatch(batchId, 30)
        );
    }

    @Transactional(readOnly = true)
    public ArchiveLockStatus lockStatus() {
        return repository.lockStatus(ARCHIVE_LOCK_NAME);
    }

    @Transactional
    public ArchiveCandidatesPreview previewCandidates(Integer retentionDays, Integer batchLimit, Integer previewLimit) {
        int resolvedRetentionDays = positiveOrDefault(retentionDays, defaultRetentionDays, 90);
        int resolvedBatchLimit = batchLimit(batchLimit);
        int resolvedPreviewLimit = Math.min(Math.max(positiveOrDefault(previewLimit, 8, 8), 1), 30);
        LocalDate today = LocalDate.now(clock);
        LocalDate cutoffDate = today.minusDays(resolvedRetentionDays);
        LocalDate currentMonthStart = today.withDayOfMonth(1);

        long eligibleOrders = repository.countEligibleOrders(cutoffDate);
        repository.prepareCandidateOrders(cutoffDate, resolvedBatchLimit);
        ArchiveCandidateCounts selected = repository.countPreparedCandidates();
        long missingClosedAnalyticsMonths =
                repository.countMissingClosedAnalyticsMonthsForPreparedCandidates(currentMonthStart);

        return new ArchiveCandidatesPreview(
                cutoffDate,
                resolvedRetentionDays,
                resolvedBatchLimit,
                eligibleOrders,
                selected,
                missingClosedAnalyticsMonths,
                repository.findPreparedCandidateOrders(resolvedPreviewLimit)
        );
    }

    public ArchiveOrdersSettingsResponse settings() {
        RuntimeSettings settings = runtimeSettings();
        return new ArchiveOrdersSettingsResponse(
                positiveOrDefault(null, boardLiveSliceRetentionDays, 90),
                settings.retentionDays(),
                settings.batchSize(),
                Math.max(maxBatchLimit, 1),
                settings.applyEnabled(),
                settings.scheduleWorkerEnabled(),
                settings.scheduleEnabled(),
                settings.runMode(),
                settings.reason(),
                settings.scheduleTime(),
                settings.scheduleCron(),
                settings.scheduleZone()
        );
    }

    @Transactional
    public ArchiveOrdersSettingsResponse updateSettings(ArchiveOrdersSettingsRequest request) {
        if (appSettingService == null) {
            throw new IllegalStateException("Archive settings storage is not available");
        }
        ArchiveOrdersSettingsRequest value = request == null
                ? new ArchiveOrdersSettingsRequest(null, null, null, null, null, null, null, null, null, null)
                : request;
        RuntimeSettings currentSettings = runtimeSettings();

        int resolvedRetentionDays = positiveOrDefault(value.archiveRetentionDays(), defaultRetentionDays, 90);
        int resolvedBatchSize = batchLimit(value.batchSize());
        boolean resolvedApplyEnabled = value.applyEnabled() == null
                ? currentSettings.applyEnabled()
                : Boolean.TRUE.equals(value.applyEnabled());
        boolean resolvedScheduleWorkerEnabled = value.scheduleWorkerEnabled() == null
                ? currentSettings.scheduleWorkerEnabled()
                : Boolean.TRUE.equals(value.scheduleWorkerEnabled());
        boolean resolvedScheduleEnabled = value.scheduleEnabled() == null
                ? currentSettings.scheduleEnabled()
                : Boolean.TRUE.equals(value.scheduleEnabled());
        String resolvedRunMode = normalizeRunMode(value.runMode());
        if (RUN_MODE_LIVE.equals(resolvedRunMode) && !resolvedApplyEnabled) {
            throw new IllegalArgumentException("Live archive mode requires archive apply enabled");
        }
        String resolvedReason = normalizeReason(StringUtils.hasText(value.reason()) ? value.reason() : DEFAULT_REASON);
        String resolvedScheduleZone = normalizeRequestZone(value.scheduleZone(), currentSettings.scheduleZone());
        String resolvedScheduleCron = normalizeRequestCron(
                value.scheduleCron(),
                value.scheduleTime(),
                currentSettings.scheduleCron()
        );

        appSettingService.setInt(AppSettingService.ARCHIVE_ORDERS_RETENTION_DAYS, resolvedRetentionDays);
        appSettingService.setInt(AppSettingService.ARCHIVE_ORDERS_BATCH_SIZE, resolvedBatchSize);
        appSettingService.setBoolean(AppSettingService.ARCHIVE_ORDERS_APPLY_ENABLED, resolvedApplyEnabled);
        appSettingService.setBoolean(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_WORKER_ENABLED, resolvedScheduleWorkerEnabled);
        appSettingService.setBoolean(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_ENABLED, resolvedScheduleEnabled);
        appSettingService.setString(AppSettingService.ARCHIVE_ORDERS_RUN_MODE, resolvedRunMode);
        appSettingService.setString(AppSettingService.ARCHIVE_ORDERS_REASON, resolvedReason);
        appSettingService.setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_CRON, resolvedScheduleCron);
        appSettingService.setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_ZONE, resolvedScheduleZone);

        return settings();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Object runScheduledConfiguredArchive() {
        RuntimeSettings settings = runtimeSettings();
        if (!settings.scheduleWorkerEnabled()) {
            log.debug("Scheduled order archive skipped: worker is disabled");
            return null;
        }
        if (!settings.scheduleEnabled()) {
            log.debug("Scheduled order archive skipped: runtime schedule is disabled");
            return null;
        }

        if (RUN_MODE_LIVE.equals(settings.runMode())) {
            return runArchive(settings.retentionDays(), settings.batchSize(), settings.reason(), true);
        }

        return runDryRun(settings.retentionDays(), settings.batchSize(), settings.reason());
    }

    @Transactional
    public boolean claimScheduledArchiveRun(String runKey) {
        if (!StringUtils.hasText(runKey)) {
            throw new IllegalArgumentException("Scheduled archive run key is required");
        }
        if (appSettingService == null) {
            return true;
        }

        String normalizedRunKey = runKey.trim();
        String lastRunKey = appSettingService.getString(
                AppSettingService.ARCHIVE_ORDERS_SCHEDULE_LAST_RUN_KEY,
                ""
        );
        if (normalizedRunKey.equals(lastRunKey)) {
            return false;
        }

        appSettingService.setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_LAST_RUN_KEY, normalizedRunKey);
        appSettingService.setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                new ScheduledRetryState(normalizedRunKey, 1, 0L, clock.instant().getEpochSecond()).format());
        return true;
    }

    /** A completed run ends the retries of its run key, even in a newer process. */
    @Transactional
    public void recordScheduledArchiveSuccess(String runKey) {
        if (appSettingService == null || !StringUtils.hasText(runKey)) {
            return;
        }
        ScheduledRetryState state = ScheduledRetryState.parse(
                appSettingService.getString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE, ""));
        if (state != null && state.runKey().equals(runKey.trim())) {
            appSettingService.setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                    new ScheduledRetryState(state.runKey(), state.attempts(), COMPLETED, state.startedEpochSecond())
                            .format());
        }
    }

    /**
     * A failed scheduled run may be repeated within its catch-up window: once an hour, or at once in a newer process
     * (a deploy after the failure may carry the fix), at most {@link #SCHEDULED_ATTEMPTS} attempts per run key. An
     * attempt that a restart cut off before its outcome was recorded counts as failed in the newer process. Until
     * 01.12.2026 the claimed run key ended the day, so the fix deployed 22 minutes after the failed run of 30.11 was
     * not allowed to run.
     */
    @Transactional
    public boolean claimScheduledArchiveRetry(String runKey, Instant processStartedAt) {
        if (appSettingService == null || !StringUtils.hasText(runKey)) {
            return false;
        }
        ScheduledRetryState state = ScheduledRetryState.parse(
                appSettingService.getString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE, ""));
        Instant now = clock.instant();
        if (state == null || !state.runKey().equals(runKey.trim()) || !state.retryAllowed(now, processStartedAt)) {
            return false;
        }
        appSettingService.setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                new ScheduledRetryState(state.runKey(), state.attempts() + 1, 0L, now.getEpochSecond()).format());
        return true;
    }

    /**
     * Records a failed scheduled run in a transaction of its own, after the run's transaction rolled back: the
     * retry state, and for a live run a FAILED row of the archive journal that the archive health metrics, the
     * stale-archive alert and the daily server report read. A failed run used to leave only one log line.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordScheduledArchiveFailure(String runKey, Instant startedAt, RuntimeException failure) {
        if (appSettingService == null || !StringUtils.hasText(runKey)) {
            return;
        }
        String normalizedRunKey = runKey.trim();
        ScheduledRetryState previous = ScheduledRetryState.parse(
                appSettingService.getString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE, ""));
        boolean sameRun = previous != null && previous.runKey().equals(normalizedRunKey);
        int attempts = sameRun ? previous.attempts() : 1;
        long attemptStarted = sameRun && previous.startedEpochSecond() > 0
                ? previous.startedEpochSecond()
                : (startedAt == null ? clock.instant() : startedAt).getEpochSecond();
        appSettingService.setString(AppSettingService.ARCHIVE_ORDERS_SCHEDULE_RETRY_STATE,
                new ScheduledRetryState(normalizedRunKey, attempts, clock.instant().getEpochSecond(), attemptStarted)
                        .format());

        RuntimeSettings settings = runtimeSettings();
        if (!RUN_MODE_LIVE.equals(settings.runMode()) || failure instanceof OrderArchiveAlreadyRunningException) {
            return;
        }
        try {
            repository.insertFailedArchiveBatch(
                    startedAt == null ? LocalDateTime.now(clock) : LocalDateTime.ofInstant(startedAt, clock.getZone()),
                    LocalDateTime.now(clock),
                    settings.reason(),
                    settings.retentionDays(),
                    "scheduled run " + normalizedRunKey + ", attempt " + attempts + " of " + SCHEDULED_ATTEMPTS
                            + " failed: " + failureSummary(failure)
            );
        } catch (DataAccessException journalUnavailable) {
            // The retry state above still commits: a lost journal row must not also cost the retry.
            log.error("Order archive FAILED row could not be written: runKey={}", normalizedRunKey, journalUnavailable);
        }
    }

    /** Our own fence and guard messages name ids only; anything else (driver, SQL) stays in the application log. */
    static String failureSummary(RuntimeException failure) {
        if (failure instanceof IllegalStateException || failure instanceof IllegalArgumentException) {
            String message = failure.getMessage();
            return StringUtils.hasText(message) ? message : failure.getClass().getSimpleName();
        }
        return failure.getClass().getSimpleName() + " (details in the application log)";
    }

    private String heldBackMessage(LocalDate cutoffDate) {
        long held = repository.countHeldBackOrders(cutoffDate);
        if (held <= 0) {
            return "; " + HELD_BACK_ORDERS_KEY + "=0";
        }
        List<Long> sample = repository.findHeldBackOrderIds(cutoffDate, HELD_BACK_SAMPLE);
        return "; " + HELD_BACK_ORDERS_KEY + "=" + held + "; heldBackSample=" + sample.stream()
                .map(String::valueOf)
                .collect(java.util.stream.Collectors.joining(","));
    }

    /** Marks a run key whose last attempt completed; no retry follows it. */
    static final long COMPLETED = -1L;

    /**
     * One scheduled run key: attempts started, when the latest attempt failed (0 while it has no outcome,
     * {@link #COMPLETED} once it completed) and when it started. Three-part values written before 01.12.2026 stay
     * readable.
     */
    record ScheduledRetryState(String runKey, int attempts, long lastFailedEpochSecond, long startedEpochSecond) {

        static ScheduledRetryState parse(String value) {
            if (!StringUtils.hasText(value)) {
                return null;
            }
            String[] parts = value.split("\\|");
            if ((parts.length != 3 && parts.length != 4) || !StringUtils.hasText(parts[0])) {
                return null;
            }
            try {
                return new ScheduledRetryState(parts[0].trim(), Integer.parseInt(parts[1].trim()),
                        Long.parseLong(parts[2].trim()), parts.length == 4 ? Long.parseLong(parts[3].trim()) : 0L);
            } catch (NumberFormatException invalid) {
                return null;
            }
        }

        String format() {
            return runKey + "|" + attempts + "|" + lastFailedEpochSecond + "|" + startedEpochSecond;
        }

        boolean retryAllowed(Instant now, Instant processStartedAt) {
            if (lastFailedEpochSecond == COMPLETED || attempts >= SCHEDULED_ATTEMPTS) {
                return false;
            }
            if (lastFailedEpochSecond == 0) {
                // No outcome recorded: still running in this process, or cut off together with an older one.
                return startedEpochSecond > 0 && processStartedAt != null
                        && processStartedAt.isAfter(Instant.ofEpochSecond(startedEpochSecond));
            }
            Instant failedAt = Instant.ofEpochSecond(lastFailedEpochSecond);
            boolean restartedSinceFailure = processStartedAt != null && processStartedAt.isAfter(failedAt);
            return restartedSinceFailure || !now.isBefore(failedAt.plus(SCHEDULED_RETRY_DELAY));
        }
    }

    void setDefaultRetentionDays(int defaultRetentionDays) {
        this.defaultRetentionDays = defaultRetentionDays;
    }

    void setDefaultBatchLimit(int defaultBatchLimit) {
        this.defaultBatchLimit = defaultBatchLimit;
    }

    void setMaxBatchLimit(int maxBatchLimit) {
        this.maxBatchLimit = maxBatchLimit;
    }

    void setApplyEnabled(boolean applyEnabled) {
        this.defaultApplyEnabled = applyEnabled;
    }

    private void verifyArchiveComplete(ArchiveCandidateCounts selected, ArchiveCandidateCounts archived) {
        if (!selected.equals(archived)) {
            throw new IllegalStateException("Archive copy verification failed: selected=" + selected + ", archived=" + archived);
        }
    }

    private void verifyDeleteComplete(ArchiveCandidateCounts selected, ArchiveCandidateCounts deleted) {
        if (!selected.equals(deleted)) {
            throw new IllegalStateException("Archive delete verification failed: selected=" + selected + ", deleted=" + deleted);
        }
    }

    private void acquireArchiveLock() {
        if (!repository.tryAcquireArchiveLock(ARCHIVE_LOCK_NAME, 0)) {
            throw new OrderArchiveAlreadyRunningException();
        }
    }

    /** Another archive run holds the lock: not a failure of the archive itself, so no FAILED row. */
    static final class OrderArchiveAlreadyRunningException extends IllegalStateException {
        OrderArchiveAlreadyRunningException() {
            super("Order archive is already running");
        }
    }

    private PaymentLinkArchiveService requirePaymentLinkArchiveService() {
        if (paymentLinkArchiveService == null) {
            throw new IllegalStateException("Payment link archive service is not available");
        }
        return paymentLinkArchiveService;
    }

    private int batchLimit(Integer value) {
        int fallback = positiveOrDefault(null, defaultBatchLimit, 500);
        int resolved = positiveOrDefault(value, fallback, 500);
        int max = Math.max(maxBatchLimit, 1);
        return Math.min(resolved, max);
    }

    private int positiveOrDefault(Integer value, int configuredDefault, int hardDefault) {
        if (value != null && value > 0) {
            return value;
        }
        if (configuredDefault > 0) {
            return configuredDefault;
        }
        return hardDefault;
    }

    private String normalizeReason(String reason) {
        String value = reason == null || reason.isBlank()
                ? "orders-retention-dry-run"
                : reason.trim();
        return value.length() <= 100 ? value : value.substring(0, 100);
    }

    private RuntimeSettings runtimeSettings() {
        int retentionDays = appSettingService == null
                ? positiveOrDefault(null, defaultRetentionDays, 90)
                : appSettingService.getInt(
                        AppSettingService.ARCHIVE_ORDERS_RETENTION_DAYS,
                        positiveOrDefault(null, defaultRetentionDays, 90)
                );
        int batchSize = appSettingService == null
                ? positiveOrDefault(null, defaultBatchLimit, 500)
                : appSettingService.getInt(
                        AppSettingService.ARCHIVE_ORDERS_BATCH_SIZE,
                        positiveOrDefault(null, defaultBatchLimit, 500)
                );
        boolean runtimeScheduleEnabled = appSettingService != null && appSettingService.getBoolean(
                AppSettingService.ARCHIVE_ORDERS_SCHEDULE_ENABLED,
                false
        );
        boolean applyEnabled = appSettingService == null
                ? defaultApplyEnabled
                : appSettingService.getBoolean(AppSettingService.ARCHIVE_ORDERS_APPLY_ENABLED, defaultApplyEnabled);
        boolean scheduleWorkerEnabled = appSettingService == null
                ? defaultScheduleWorkerEnabled
                : appSettingService.getBoolean(
                        AppSettingService.ARCHIVE_ORDERS_SCHEDULE_WORKER_ENABLED,
                        defaultScheduleWorkerEnabled
                );
        String runMode = appSettingService == null
                ? RUN_MODE_DRY_RUN
                : appSettingService.getString(AppSettingService.ARCHIVE_ORDERS_RUN_MODE, RUN_MODE_DRY_RUN);
        String reason = appSettingService == null
                ? DEFAULT_REASON
                : appSettingService.getString(AppSettingService.ARCHIVE_ORDERS_REASON, DEFAULT_REASON);
        String scheduleCron = appSettingService == null
                ? normalizeConfiguredCron(defaultScheduleCron, DEFAULT_SCHEDULE_CRON)
                : normalizeConfiguredCron(
                        appSettingService.getString(
                                AppSettingService.ARCHIVE_ORDERS_SCHEDULE_CRON,
                                normalizeConfiguredCron(defaultScheduleCron, DEFAULT_SCHEDULE_CRON)
                        ),
                        DEFAULT_SCHEDULE_CRON
                );
        String scheduleZone = appSettingService == null
                ? normalizeConfiguredZone(defaultScheduleZone, DEFAULT_ZONE.getId())
                : normalizeConfiguredZone(
                        appSettingService.getString(
                                AppSettingService.ARCHIVE_ORDERS_SCHEDULE_ZONE,
                                normalizeConfiguredZone(defaultScheduleZone, DEFAULT_ZONE.getId())
                        ),
                        DEFAULT_ZONE.getId()
                );
        String normalizedRunMode = normalizeRunMode(runMode);
        if (RUN_MODE_LIVE.equals(normalizedRunMode) && !applyEnabled) {
            normalizedRunMode = RUN_MODE_DRY_RUN;
        }

        return new RuntimeSettings(
                positiveOrDefault(retentionDays, defaultRetentionDays, 90),
                batchLimit(batchSize),
                applyEnabled,
                scheduleWorkerEnabled,
                runtimeScheduleEnabled,
                normalizedRunMode,
                normalizeReason(reason),
                scheduleTimeFromCron(scheduleCron),
                scheduleCron,
                scheduleZone
        );
    }

    private String normalizeRunMode(String runMode) {
        String value = StringUtils.hasText(runMode) ? runMode.trim().toLowerCase() : RUN_MODE_DRY_RUN;
        if (RUN_MODE_DRY_RUN.equals(value) || RUN_MODE_LIVE.equals(value)) {
            return value;
        }
        throw new IllegalArgumentException("Archive run mode must be dry-run or live");
    }

    private String normalizeRequestCron(String scheduleCron, String scheduleTime, String fallback) {
        String value = StringUtils.hasText(scheduleTime)
                ? dailyCronFromTime(scheduleTime)
                : (StringUtils.hasText(scheduleCron) ? scheduleCron.trim() : fallback);
        if (!CronExpression.isValidExpression(value)) {
            throw new IllegalArgumentException("Archive schedule cron is invalid");
        }
        return value;
    }

    private String normalizeConfiguredCron(String scheduleCron, String fallback) {
        String value = StringUtils.hasText(scheduleCron) ? scheduleCron.trim() : fallback;
        if (CronExpression.isValidExpression(value)) {
            return value;
        }
        if (CronExpression.isValidExpression(fallback)) {
            return fallback;
        }
        return DEFAULT_SCHEDULE_CRON;
    }

    private String normalizeRequestZone(String scheduleZone, String fallback) {
        String value = StringUtils.hasText(scheduleZone) ? scheduleZone.trim() : fallback;
        try {
            return ZoneId.of(value).getId();
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException("Archive schedule zone is invalid", exception);
        }
    }

    private String normalizeConfiguredZone(String scheduleZone, String fallback) {
        String value = StringUtils.hasText(scheduleZone) ? scheduleZone.trim() : fallback;
        try {
            return ZoneId.of(value).getId();
        } catch (DateTimeException exception) {
            return fallback;
        }
    }

    private String dailyCronFromTime(String scheduleTime) {
        LocalTime time = parseScheduleTime(scheduleTime);
        return "0 " + time.getMinute() + " " + time.getHour() + " * * *";
    }

    private LocalTime parseScheduleTime(String scheduleTime) {
        String value = scheduleTime == null ? "" : scheduleTime.trim();
        try {
            return LocalTime.parse(value, LENIENT_SCHEDULE_TIME_FORMATTER).withSecond(0).withNano(0);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Archive schedule time must be HH:mm", exception);
        }
    }

    private String scheduleTimeFromCron(String scheduleCron) {
        String[] fields = scheduleCron == null ? new String[0] : scheduleCron.trim().split("\\s+");
        if (fields.length != 6) {
            return "";
        }
        if (!"0".equals(fields[0]) || !dailyCronWildcard(fields[3]) || !"*".equals(fields[4]) || !dailyCronWildcard(fields[5])) {
            return "";
        }
        try {
            int minute = Integer.parseInt(fields[1]);
            int hour = Integer.parseInt(fields[2]);
            if (minute < 0 || minute > 59 || hour < 0 || hour > 23) {
                return "";
            }
            return LocalTime.of(hour, minute).format(SCHEDULE_TIME_FORMATTER);
        } catch (NumberFormatException exception) {
            return "";
        }
    }

    private boolean dailyCronWildcard(String field) {
        return "*".equals(field) || "?".equals(field);
    }

    private record RuntimeSettings(
            int retentionDays,
            int batchSize,
            boolean applyEnabled,
            boolean scheduleWorkerEnabled,
            boolean scheduleEnabled,
            String runMode,
            String reason,
            String scheduleTime,
            String scheduleCron,
            String scheduleZone
    ) {
    }
}
