package com.hunt.otziv.manager_control.service;

import com.hunt.otziv.business_audit.service.BusinessAuditService;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.manager_control.dto.ManagerControlRefreshRequest;
import com.hunt.otziv.manager_control.dto.ManagerControlRefreshResponse;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.ActorSecurity;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.ActiveRefreshConflictException;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.ClaimedRefreshJob;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.RefreshJob;
import com.hunt.otziv.u_users.model.Role;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.repository.UserRepository;
import java.security.Principal;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@Slf4j
public class ManagerControlRefreshService {

    private static final String ENABLED_SETTING = "manager-control.async-refresh.enabled";
    private static final Duration PROCESSING_LEASE = Duration.ofMinutes(15);
    private static final Duration PROCESSING_HEARTBEAT = Duration.ofMinutes(1);
    private static final Set<String> ALLOWED_ROLES = Set.of(
            "ROLE_ADMIN",
            "ROLE_OWNER",
            "ROLE_MANAGER"
    );

    private final ManagerControlRefreshJobStore jobStore;
    private final ManagerControlService managerControlService;
    private final UserRepository userRepository;
    private final AppSettingService appSettingService;
    private final BusinessAuditService businessAuditService;
    private final ManagerControlPerformanceMetrics performanceMetrics;
    private final TaskExecutor refreshExecutor;
    private final TaskScheduler heartbeatScheduler;
    private final Set<Long> scheduledJobs = ConcurrentHashMap.newKeySet();

    @Value("${otziv.instance-id:${HOSTNAME:local}}")
    private String instanceId = "local";

    public ManagerControlRefreshService(
            ManagerControlRefreshJobStore jobStore,
            ManagerControlService managerControlService,
            UserRepository userRepository,
            AppSettingService appSettingService,
            BusinessAuditService businessAuditService,
            ManagerControlPerformanceMetrics performanceMetrics,
            @Qualifier("managerControlRefreshExecutor") TaskExecutor refreshExecutor,
            @Qualifier("managerControlRefreshHeartbeatScheduler") TaskScheduler heartbeatScheduler
    ) {
        this.jobStore = jobStore;
        this.managerControlService = managerControlService;
        this.userRepository = userRepository;
        this.appSettingService = appSettingService;
        this.businessAuditService = businessAuditService;
        this.performanceMetrics = performanceMetrics;
        this.refreshExecutor = refreshExecutor;
        this.heartbeatScheduler = heartbeatScheduler;
    }

    public ManagerControlRefreshResponse submit(
            ManagerControlRefreshRequest request,
            Principal principal,
            Authentication ignoredTokenAuthentication
    ) {
        if (!isEnabled()) {
            // A dark-launched endpoint looks unavailable to older clients. The
            // synchronous endpoints remain the explicit fallback and rollback path.
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Фоновое обновление пока выключено");
        }
        User actor = currentActor(principal);
        Authentication canonical = canonicalAuthentication(actor);
        requireAllowedRole(canonical.getAuthorities());

        Long managerId = request == null ? null : request.managerId();
        managerControlService.assertRefreshAccess(managerId, canonical, canonical);
        RefreshJob job;
        try {
            job = jobStore.createOrFind(actor.getId(), actor.getAuthEpoch(), managerId);
        } catch (ActiveRefreshConflictException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Дождитесь завершения детального обновления перед общим обновлением"
            );
        }
        performanceMetrics.refreshSubmitted(job.newlyCreated());
        businessAuditService.recordSafely(
                "MANAGER_CONTROL_REFRESH_REQUESTED",
                "MANAGER_CONTROL_REFRESH",
                job.jobId(),
                null,
                null,
                null,
                job.status(),
                targetDetails(managerId)
        );

        if ("PENDING".equals(job.status())) {
            enqueue(job.rowId());
        }
        return jobStore.findVisible(job.jobId(), actor.getId(), isAdministrator(canonical.getAuthorities()))
                .map(this::toResponse)
                .orElseGet(() -> toResponse(job));
    }

    public ManagerControlRefreshResponse status(
            String jobId,
            Principal principal,
            Authentication ignoredTokenAuthentication
    ) {
        String normalizedJobId = normalizedJobId(jobId);
        User actor = currentActor(principal);
        Authentication canonical = canonicalAuthentication(actor);
        requireAllowedRole(canonical.getAuthorities());
        return jobStore.findVisible(
                        normalizedJobId,
                        actor.getId(),
                        isAdministrator(canonical.getAuthorities())
                )
                .map(this::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Задача обновления не найдена"));
    }

    public boolean isEnabled() {
        return appSettingService.getBooleanFreshFailClosed(ENABLED_SETTING, false);
    }

    public int recoverPending() {
        try {
            if (!isEnabled()) {
                return 0;
            }
            int queued = 0;
            for (Long rowId : jobStore.recoverableIds(10)) {
                if (rowId != null && enqueue(rowId)) {
                    queued++;
                }
            }
            try {
                jobStore.purgeExpired(100);
            } catch (RuntimeException exception) {
                log.warn(
                        "MANAGER_CONTROL_REFRESH_PURGE_FAILED failureType={}",
                        exception.getClass().getSimpleName()
                );
            }
            return queued;
        } finally {
            observeQueueHealth();
        }
    }

    void run(long rowId) {
        try {
            ClaimedRefreshJob job = jobStore.claim(rowId, normalizedInstanceId(), PROCESSING_LEASE)
                    .orElse(null);
            if (job == null) {
                return;
            }
            runClaimed(job);
        } finally {
            observeQueueHealth();
        }
    }

    private void runClaimed(ClaimedRefreshJob job) {
        if (!isEnabled()) {
            jobStore.releaseClaim(job);
            return;
        }

        ActorSecurity actor = jobStore.actorSecurity(job.actorId()).orElse(null);
        if (!validActor(actor, job.authEpoch())) {
            if (jobStore.markFailed(job, "AUTH_REVOKED")) {
                performanceMetrics.refreshFailed();
                auditCompletion(job, "FAILED", "AUTH_REVOKED");
            }
            return;
        }

        AtomicBoolean leaseOwned = new AtomicBoolean(true);
        AtomicBoolean leaseLossReported = new AtomicBoolean(false);
        AtomicBoolean finishing = new AtomicBoolean(false);
        AtomicLong leaseSafeUntilNanos = new AtomicLong(nextLeaseSafetyDeadline());
        ScheduledFuture<?> heartbeat;
        try {
            heartbeat = heartbeatScheduler.scheduleAtFixedRate(
                    () -> renewLease(job, leaseOwned, leaseLossReported, finishing, leaseSafeUntilNanos),
                    PROCESSING_HEARTBEAT
            );
        } catch (RuntimeException exception) {
            jobStore.releaseClaim(job);
            performanceMetrics.refreshQueueRejected();
            log.warn(
                    "MANAGER_CONTROL_REFRESH_HEARTBEAT_REJECTED jobId={} failureType={}",
                    job.jobId(),
                    exception.getClass().getSimpleName()
            );
            return;
        }
        if (heartbeat == null) {
            jobStore.releaseClaim(job);
            performanceMetrics.refreshQueueRejected();
            return;
        }

        Authentication canonical = canonicalAuthentication(actor);
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext current = SecurityContextHolder.createEmptyContext();
        current.setAuthentication(canonical);
        SecurityContextHolder.setContext(current);
        try {
            managerControlService.assertRefreshAccess(job.managerId(), canonical, canonical);
            ManagerControlRefreshFence.within(
                    () -> safelyOwnsLease(leaseOwned, leaseSafeUntilNanos),
                    () -> {
                        if (job.managerId() == null) {
                            return managerControlService.syncToday(canonical, canonical);
                        }
                        return managerControlService.syncManagerDetails(job.managerId(), canonical, canonical);
                    }
            );
            if (safelyOwnsLease(leaseOwned, leaseSafeUntilNanos)) {
                finishing.set(true);
                if (jobStore.markSucceeded(job)) {
                    performanceMetrics.refreshSucceeded();
                    auditCompletion(job, "SUCCEEDED", null);
                } else {
                    reportLeaseLost(leaseOwned, leaseLossReported);
                }
            } else {
                reportLeaseLost(leaseOwned, leaseLossReported);
            }
        } catch (ManagerControlRefreshFence.LeaseLostException exception) {
            reportLeaseLost(leaseOwned, leaseLossReported);
            log.warn("MANAGER_CONTROL_REFRESH_LEASE_FENCED jobId={}", job.jobId());
        } catch (ResponseStatusException exception) {
            String failureCode = exception.getStatusCode().is4xxClientError()
                    ? "ACCESS_REVOKED"
                    : "REFRESH_FAILED";
            boolean safeLease = safelyOwnsLease(leaseOwned, leaseSafeUntilNanos);
            finishing.set(true);
            boolean terminal = safeLease && jobStore.markFailed(job, failureCode);
            if (terminal) {
                performanceMetrics.refreshFailed();
                auditCompletion(job, "FAILED", failureCode);
            } else {
                reportLeaseLost(leaseOwned, leaseLossReported);
            }
            log.warn(
                    "MANAGER_CONTROL_REFRESH_FAILED jobId={} failureCode={} failureType={}",
                    job.jobId(),
                    failureCode,
                    exception.getClass().getSimpleName()
            );
        } catch (Exception exception) {
            boolean safeLease = safelyOwnsLease(leaseOwned, leaseSafeUntilNanos);
            finishing.set(true);
            boolean terminal = safeLease && jobStore.markFailed(job, "REFRESH_FAILED");
            if (terminal) {
                performanceMetrics.refreshFailed();
                auditCompletion(job, "FAILED", "REFRESH_FAILED");
            } else {
                reportLeaseLost(leaseOwned, leaseLossReported);
            }
            log.error(
                    "MANAGER_CONTROL_REFRESH_FAILED jobId={} failureCode=REFRESH_FAILED failureType={}",
                    job.jobId(),
                    exception.getClass().getSimpleName()
            );
        } finally {
            heartbeat.cancel(false);
            SecurityContextHolder.setContext(previous);
        }
    }

    private boolean enqueue(long rowId) {
        if (!scheduledJobs.add(rowId)) {
            return true;
        }
        try {
            refreshExecutor.execute(() -> {
                try {
                    run(rowId);
                } finally {
                    scheduledJobs.remove(rowId);
                }
            });
            return true;
        } catch (RuntimeException exception) {
            scheduledJobs.remove(rowId);
            performanceMetrics.refreshQueueRejected();
            log.warn(
                    "MANAGER_CONTROL_REFRESH_QUEUE_REJECTED rowId={} failureType={}",
                    rowId,
                    exception.getClass().getSimpleName()
            );
            return false;
        }
    }

    private void renewLease(
            ClaimedRefreshJob job,
            AtomicBoolean leaseOwned,
            AtomicBoolean leaseLossReported,
            AtomicBoolean finishing,
            AtomicLong leaseSafeUntilNanos
    ) {
        if (!leaseOwned.get() || finishing.get()) {
            return;
        }
        try {
            if (jobStore.renewLease(job, PROCESSING_LEASE)) {
                leaseSafeUntilNanos.set(nextLeaseSafetyDeadline());
            } else if (!finishing.get()) {
                reportLeaseLost(leaseOwned, leaseLossReported);
                log.warn("MANAGER_CONTROL_REFRESH_LEASE_LOST jobId={}", job.jobId());
            }
        } catch (RuntimeException exception) {
            if (!finishing.get() && System.nanoTime() >= leaseSafeUntilNanos.get()) {
                reportLeaseLost(leaseOwned, leaseLossReported);
            }
            log.warn(
                    "MANAGER_CONTROL_REFRESH_HEARTBEAT_FAILED jobId={} failureType={}",
                    job.jobId(),
                    exception.getClass().getSimpleName()
            );
        }
    }

    private boolean safelyOwnsLease(AtomicBoolean leaseOwned, AtomicLong leaseSafeUntilNanos) {
        return leaseOwned.get() && System.nanoTime() < leaseSafeUntilNanos.get();
    }

    void observeQueueHealth() {
        try {
            performanceMetrics.updateQueueHealth(jobStore.queueHealth());
        } catch (RuntimeException exception) {
            performanceMetrics.queueUnavailable();
            log.warn(
                    "MANAGER_CONTROL_REFRESH_QUEUE_HEALTH_FAILED failureType={}",
                    exception.getClass().getSimpleName()
            );
        }
    }

    private void reportLeaseLost(
            AtomicBoolean leaseOwned,
            AtomicBoolean leaseLossReported
    ) {
        leaseOwned.set(false);
        if (leaseLossReported.compareAndSet(false, true)) {
            performanceMetrics.refreshLeaseLost();
        }
    }

    private long nextLeaseSafetyDeadline() {
        Duration safetyWindow = PROCESSING_LEASE.minus(PROCESSING_HEARTBEAT.multipliedBy(2));
        return System.nanoTime() + safetyWindow.toNanos();
    }

    private User currentActor(Principal principal) {
        String username = principal == null ? null : principal.getName();
        if (username == null || username.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Требуется авторизация");
        }
        User actor = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Пользователь не найден"));
        if (actor.getId() == null || !actor.isActive()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Сессия отозвана");
        }
        return actor;
    }

    private Authentication canonicalAuthentication(User user) {
        Collection<Role> roles = user.getRoles();
        Set<GrantedAuthority> authorities = new LinkedHashSet<>();
        if (roles != null) {
            roles.stream()
                    .filter(Objects::nonNull)
                    .map(Role::getName)
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(role -> !role.isBlank())
                    .map(this::canonicalRole)
                    .map(SimpleGrantedAuthority::new)
                    .forEach(authorities::add);
        }
        return new UsernamePasswordAuthenticationToken(user.getUsername(), null, authorities);
    }

    private Authentication canonicalAuthentication(ActorSecurity actor) {
        Set<GrantedAuthority> authorities = new LinkedHashSet<>();
        actor.roles().stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(role -> !role.isBlank())
                .map(this::canonicalRole)
                .map(SimpleGrantedAuthority::new)
                .forEach(authorities::add);
        return new UsernamePasswordAuthenticationToken(actor.username(), null, authorities);
    }

    private boolean validActor(ActorSecurity actor, long expectedAuthEpoch) {
        if (actor == null
                || actor.actorId() <= 0
                || actor.username() == null
                || actor.username().isBlank()
                || !actor.active()
                || actor.authEpoch() != expectedAuthEpoch) {
            return false;
        }
        try {
            requireAllowedRole(actor.roles().stream()
                    .map(this::canonicalRole)
                    .map(SimpleGrantedAuthority::new)
                    .toList());
            return true;
        } catch (ResponseStatusException ignored) {
            return false;
        }
    }

    private void requireAllowedRole(Collection<? extends GrantedAuthority> authorities) {
        boolean allowed = authorities != null && authorities.stream()
                .filter(Objects::nonNull)
                .map(GrantedAuthority::getAuthority)
                .map(this::canonicalRole)
                .anyMatch(ALLOWED_ROLES::contains);
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Недостаточно прав");
        }
    }

    private boolean isAdministrator(Collection<? extends GrantedAuthority> authorities) {
        return authorities != null && authorities.stream()
                .filter(Objects::nonNull)
                .map(GrantedAuthority::getAuthority)
                .map(this::canonicalRole)
                .anyMatch("ROLE_ADMIN"::equals);
    }

    private String canonicalRole(String value) {
        String role = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        return role.startsWith("ROLE_") ? role : "ROLE_" + role;
    }

    private String normalizedJobId(String value) {
        try {
            return UUID.fromString(value == null ? "" : value.trim()).toString();
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный идентификатор задачи");
        }
    }

    private ManagerControlRefreshResponse toResponse(RefreshJob job) {
        String status = switch (job.status()) {
            case "PENDING" -> "QUEUED";
            case "IN_PROGRESS" -> "RUNNING";
            case "SUCCEEDED", "FAILED" -> job.status();
            default -> "FAILED";
        };
        return new ManagerControlRefreshResponse(
                job.jobId(),
                status,
                job.managerId(),
                job.requestedAt(),
                job.startedAt(),
                job.completedAt(),
                "FAILED".equals(status) ? safeFailureCode(job.failureCode()) : null
        );
    }

    private String safeFailureCode(String value) {
        if (value == null || value.isBlank()) {
            return "REFRESH_FAILED";
        }
        return value.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_:-]", "_")
                .substring(0, Math.min(80, value.trim().length()));
    }

    private void auditCompletion(ClaimedRefreshJob job, String status, String failureCode) {
        businessAuditService.recordSafely(
                "MANAGER_CONTROL_REFRESH_COMPLETED",
                "MANAGER_CONTROL_REFRESH",
                job.jobId(),
                null,
                null,
                null,
                status,
                targetDetails(job.managerId())
                        + (failureCode == null ? "" : ";failureCode=" + failureCode)
        );
    }

    private String targetDetails(Long managerId) {
        return managerId == null ? "targetType=SUMMARY" : "targetType=MANAGER;managerId=" + managerId;
    }

    private String normalizedInstanceId() {
        String normalized = instanceId == null ? "local" : instanceId.trim();
        if (normalized.isBlank()) {
            return "local";
        }
        normalized = normalized.replaceAll("[^A-Za-z0-9._:-]", "_");
        return normalized.substring(0, Math.min(128, normalized.length()));
    }
}
