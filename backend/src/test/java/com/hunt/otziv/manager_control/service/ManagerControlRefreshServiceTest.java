package com.hunt.otziv.manager_control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hunt.otziv.business_audit.service.BusinessAuditService;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.manager_control.dto.ManagerControlRefreshRequest;
import com.hunt.otziv.manager_control.dto.ManagerControlRefreshResponse;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.ActiveRefreshConflictException;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.ActorSecurity;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.ClaimedRefreshJob;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.RefreshJob;
import com.hunt.otziv.u_users.model.Role;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.repository.UserRepository;
import java.security.Principal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class ManagerControlRefreshServiceTest {

    @Mock private ManagerControlRefreshJobStore jobStore;
    @Mock private ManagerControlService managerControlService;
    @Mock private UserRepository userRepository;
    @Mock private AppSettingService appSettingService;
    @Mock private BusinessAuditService businessAuditService;
    @Mock private ManagerControlPerformanceMetrics performanceMetrics;
    @Mock private TaskScheduler heartbeatScheduler;

    private TaskExecutor executor;
    private ManagerControlRefreshService service;
    private User actor;
    private Principal principal;
    private Authentication requestAuthentication;

    @BeforeEach
    void setUp() {
        executor = task -> { };
        service = service(executor);
        Role role = new Role();
        role.setName("ROLE_MANAGER");
        actor = User.builder()
                .id(7L)
                .username("manager")
                .active(true)
                .authEpoch(4L)
                .roles(List.of(role))
                .build();
        principal = () -> "manager";
        requestAuthentication = new UsernamePasswordAuthenticationToken("manager", "token", List.of());
    }

    @Test
    void endpointIsDarkLaunchedByDefault() {
        when(appSettingService.getBooleanFreshFailClosed("manager-control.async-refresh.enabled", false)).thenReturn(false);

        assertThatThrownBy(() -> service.submit(null, principal, requestAuthentication))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception ->
                        assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        verify(userRepository, never()).findByUsername(any());
        verify(jobStore, never()).createOrFind(anyLong(), anyLong(), any());
    }

    @Test
    void submitUsesDatabaseRolesAndObjectAuthorization() {
        when(appSettingService.getBooleanFreshFailClosed("manager-control.async-refresh.enabled", false)).thenReturn(true);
        when(userRepository.findByUsername("manager")).thenReturn(Optional.of(actor));
        RefreshJob job = job(11L, "PENDING", 55L, null);
        when(jobStore.createOrFind(7L, 4L, 55L)).thenReturn(job);

        ManagerControlRefreshResponse response = service.submit(
                new ManagerControlRefreshRequest(55L),
                principal,
                requestAuthentication
        );

        assertThat(response.status()).isEqualTo("QUEUED");
        assertThat(response.managerId()).isEqualTo(55L);
        verify(managerControlService).assertRefreshAccess(eq(55L), any(Authentication.class), any(Authentication.class));
        verify(jobStore).createOrFind(7L, 4L, 55L);
    }

    @Test
    void duplicatePendingSubmissionCanBeRescheduledWithoutClaimingBeforeExecution() {
        when(appSettingService.getBooleanFreshFailClosed("manager-control.async-refresh.enabled", false)).thenReturn(true);
        when(userRepository.findByUsername("manager")).thenReturn(Optional.of(actor));
        RefreshJob existing = job(11L, "PENDING", 55L, null, false);
        when(jobStore.createOrFind(7L, 4L, 55L)).thenReturn(existing);
        when(jobStore.findVisible(existing.jobId(), 7L, false)).thenReturn(Optional.of(existing));

        ManagerControlRefreshResponse response = service.submit(
                new ManagerControlRefreshRequest(55L),
                principal,
                requestAuthentication
        );

        assertThat(response.status()).isEqualTo("QUEUED");
        verify(jobStore, never()).claim(anyLong(), any(), any());
    }

    @Test
    void summaryConflictIsReturnedWithoutStartingAnotherJob() {
        when(appSettingService.getBooleanFreshFailClosed("manager-control.async-refresh.enabled", false)).thenReturn(true);
        when(userRepository.findByUsername("manager")).thenReturn(Optional.of(actor));
        when(jobStore.createOrFind(7L, 4L, null)).thenThrow(new ActiveRefreshConflictException());

        assertThatThrownBy(() -> service.submit(null, principal, requestAuthentication))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception ->
                        assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(managerControlService).assertRefreshAccess(eq(null), any(Authentication.class), any(Authentication.class));
        verify(businessAuditService, never()).recordSafely(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void queuedJobIsRejectedAfterRoleOrEpochRevocation() {
        when(appSettingService.getBooleanFreshFailClosed("manager-control.async-refresh.enabled", false)).thenReturn(true);
        ClaimedRefreshJob claimed = new ClaimedRefreshJob(
                11L,
                "8e02059b-ea88-4fdf-94db-b2fb954c6d58",
                7L,
                4L,
                55L,
                "token"
        );
        when(jobStore.claim(eq(11L), any(), eq(Duration.ofMinutes(15))))
                .thenReturn(Optional.of(claimed));
        when(jobStore.actorSecurity(7L)).thenReturn(Optional.of(new ActorSecurity(
                7L,
                "manager",
                true,
                5L,
                Set.of("ROLE_MANAGER")
        )));
        when(jobStore.markFailed(claimed, "AUTH_REVOKED")).thenReturn(true);

        service.run(11L);

        verify(jobStore).markFailed(claimed, "AUTH_REVOKED");
        verify(managerControlService, never()).syncManagerDetails(anyLong(), any(), any());
        verify(managerControlService, never()).syncToday(any(), any());
    }

    @Test
    void workerReloadsCurrentRolesBeforeRunningTargetRefresh() {
        when(appSettingService.getBooleanFreshFailClosed("manager-control.async-refresh.enabled", false)).thenReturn(true);
        ClaimedRefreshJob claimed = new ClaimedRefreshJob(
                11L,
                "8e02059b-ea88-4fdf-94db-b2fb954c6d58",
                7L,
                4L,
                55L,
                "token"
        );
        when(jobStore.claim(eq(11L), any(), eq(Duration.ofMinutes(15))))
                .thenReturn(Optional.of(claimed));
        when(jobStore.actorSecurity(7L)).thenReturn(Optional.of(new ActorSecurity(
                7L,
                "manager",
                true,
                4L,
                Set.of("ROLE_MANAGER")
        )));
        ScheduledFuture<?> heartbeat = mock(ScheduledFuture.class);
        doReturn(heartbeat).when(heartbeatScheduler)
                .scheduleAtFixedRate(any(Runnable.class), eq(Duration.ofMinutes(1)));
        when(jobStore.markSucceeded(claimed)).thenReturn(true);

        service.run(11L);

        verify(managerControlService).assertRefreshAccess(eq(55L), any(Authentication.class), any(Authentication.class));
        verify(managerControlService).syncManagerDetails(eq(55L), any(Authentication.class), any(Authentication.class));
        verify(jobStore).markSucceeded(claimed);
        verify(jobStore, never()).markFailed(any(), any());
        verify(heartbeat).cancel(false);
    }

    @Test
    void queueSaturationLeavesPendingJobUnclaimedForDurableRetry() {
        TaskExecutor saturated = task -> {
            throw new RejectedExecutionException("full");
        };
        service = service(saturated);
        when(appSettingService.getBooleanFreshFailClosed("manager-control.async-refresh.enabled", false)).thenReturn(true);
        when(userRepository.findByUsername("manager")).thenReturn(Optional.of(actor));
        RefreshJob pending = job(11L, "PENDING", null, null);
        when(jobStore.createOrFind(7L, 4L, null)).thenReturn(pending);
        when(jobStore.findVisible(pending.jobId(), 7L, false)).thenReturn(Optional.of(pending));

        ManagerControlRefreshResponse response = service.submit(null, principal, requestAuthentication);

        assertThat(response.status()).isEqualTo("QUEUED");
        assertThat(response.failureCode()).isNull();
        verify(jobStore, never()).claim(anyLong(), any(), any());
        verify(jobStore, never()).releaseClaim(any());
        verify(jobStore, never()).markFailed(any(), any());
    }

    @Test
    void leaseIsClaimedOnlyWhenExecutorStartsTheWorker() {
        AtomicReference<Runnable> queuedTask = new AtomicReference<>();
        service = service(queuedTask::set);
        when(appSettingService.getBooleanFreshFailClosed("manager-control.async-refresh.enabled", false)).thenReturn(true);
        when(userRepository.findByUsername("manager")).thenReturn(Optional.of(actor));
        RefreshJob pending = job(11L, "PENDING", 55L, null);
        ClaimedRefreshJob claimed = new ClaimedRefreshJob(
                11L,
                pending.jobId(),
                7L,
                4L,
                55L,
                "token"
        );
        when(jobStore.createOrFind(7L, 4L, 55L)).thenReturn(pending);
        when(jobStore.findVisible(pending.jobId(), 7L, false)).thenReturn(Optional.of(pending));
        when(jobStore.claim(eq(11L), any(), eq(Duration.ofMinutes(15))))
                .thenReturn(Optional.of(claimed));
        when(jobStore.actorSecurity(7L)).thenReturn(Optional.of(new ActorSecurity(
                7L,
                "manager",
                true,
                5L,
                Set.of("ROLE_MANAGER")
        )));
        when(jobStore.markFailed(claimed, "AUTH_REVOKED")).thenReturn(true);

        service.submit(new ManagerControlRefreshRequest(55L), principal, requestAuthentication);

        assertThat(queuedTask.get()).isNotNull();
        verify(jobStore, never()).claim(anyLong(), any(), any());

        queuedTask.get().run();

        verify(jobStore).claim(eq(11L), any(), eq(Duration.ofMinutes(15)));
        verify(jobStore).markFailed(claimed, "AUTH_REVOKED");
    }

    private ManagerControlRefreshService service(TaskExecutor taskExecutor) {
        return new ManagerControlRefreshService(
                jobStore,
                managerControlService,
                userRepository,
                appSettingService,
                businessAuditService,
                performanceMetrics,
                taskExecutor,
                heartbeatScheduler
        );
    }

    private RefreshJob job(long rowId, String status, Long managerId, String failureCode) {
        return job(rowId, status, managerId, failureCode, true);
    }

    private RefreshJob job(
            long rowId,
            String status,
            Long managerId,
            String failureCode,
            boolean newlyCreated
    ) {
        LocalDateTime now = LocalDateTime.now();
        return new RefreshJob(
                rowId,
                "8e02059b-ea88-4fdf-94db-b2fb954c6d58",
                status,
                7L,
                4L,
                managerId,
                now,
                "IN_PROGRESS".equals(status) ? now : null,
                Set.of("SUCCEEDED", "FAILED").contains(status) ? now : null,
                failureCode,
                newlyCreated
        );
    }
}
