package com.hunt.otziv.worker_activity.account_action;

import java.util.Arrays;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class WorkerAccountActionCooldownServiceTest {
    private final WorkerAccountActionCooldownRepository repository = mock(WorkerAccountActionCooldownRepository.class);
    private final WorkerAccountActionCooldownService service = new WorkerAccountActionCooldownService(repository);
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        authenticate("ROLE_WORKER");
        response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest(), response));
    }

    @AfterEach
    void cleanUp() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    @Test
    void acceptedAttemptHasHeadersAndDoesNotChargeSameRequestFallbackTwice() {
        var state = WorkerAccountActionCooldownState.of(60, 61000, 1000);
        when(repository.admit("specialist"))
                .thenReturn(new WorkerAccountActionCooldownRepository.Admission(true, state));

        service.admitCurrentAction();
        service.admitCurrentAction();

        verify(repository, times(1)).admit("specialist");
        assertThat(response.getHeader("X-Worker-Account-Action-Available-At")).isEqualTo(state.availableAt().toString());
        assertThat(response.getHeader("X-Worker-Account-Action-Enabled")).isEqualTo("true");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    }

    @Test
    void rejectionKeepsExistingDeadlineAndHasStructured429WithRetryAfter() {
        var state = WorkerAccountActionCooldownState.of(60, 61000, 2000);
        when(repository.admit("specialist"))
                .thenReturn(new WorkerAccountActionCooldownRepository.Admission(false, state));

        assertThatThrownBy(service::admitCurrentAction).isInstanceOfSatisfying(
                WorkerAccountActionCooldownException.class, exception -> {
                    var result = new WorkerAccountActionCooldownExceptionHandler().handle(exception);
                    assertThat(result.getStatusCode().value()).isEqualTo(429);
                    assertThat(result.getHeaders().getFirst("Retry-After")).isEqualTo("59");
                    assertThat(result.getBody().code()).isEqualTo("WORKER_ACCOUNT_ACTION_COOLDOWN");
                    assertThat(result.getBody().availableAt()).isEqualTo(state.availableAt());
                });
    }

    @Test
    void zeroDisablesAdmissionEvenWhenPreviousPauseExists() {
        when(repository.admit("specialist")).thenReturn(new WorkerAccountActionCooldownRepository.Admission(
                true, WorkerAccountActionCooldownState.of(0, 0, 1000)));
        service.admitCurrentAction();
        assertThat(response.getHeader("X-Worker-Account-Action-Enabled")).isEqualTo("false");
    }

    @Test
    void disabledFlagAdmitsActionAndReportsConfiguredDuration() {
        when(repository.admit("specialist")).thenReturn(new WorkerAccountActionCooldownRepository.Admission(
                true, WorkerAccountActionCooldownState.of(false, 180, 181000, 1000)));

        service.admitCurrentAction();

        assertThat(response.getHeader("X-Worker-Account-Action-Enabled")).isEqualTo("false");
        assertThat(response.getHeader("X-Worker-Account-Action-Duration-Seconds")).isEqualTo("180");
        assertThat(response.getHeader("X-Worker-Account-Action-Available-At")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_ADMIN", "ROLE_OWNER", "ROLE_MANAGER", "ROLE_OPERATOR"})
    void nonWorkersAreNotLimited(String role) {
        authenticate(role);
        service.admitCurrentAction();
        assertThat(service.currentState().enabled()).isFalse();
        verifyNoInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_ADMIN", "ROLE_OWNER", "ROLE_MANAGER"})
    void staffPrivilegeOverridesWorkerRole(String role) {
        authenticate("ROLE_WORKER", role);
        service.admitCurrentAction();
        assertThat(service.currentState().enabled()).isFalse();
        verifyNoInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "-1", "3601", "60.5"})
    void invalidStoredDurationUsesSafeDefault(String duration) {
        assertThat(WorkerAccountActionCooldownRepository.parseDuration(duration)).isEqualTo(60);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "invalid", "2", "60", "off"})
    void absentOrMalformedEnabledSettingKeepsLegacyEnabledDefault(String enabled) {
        assertThat(WorkerAccountActionCooldownRepository.parseEnabled(enabled)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "0", "no", "NO", " false "})
    void explicitFalseSettingDisablesThePolicy(String enabled) {
        assertThat(WorkerAccountActionCooldownRepository.parseEnabled(enabled)).isFalse();
    }

    @Test
    void disabledStateIgnoresDeadlineAndPositiveRemainingSecondsRoundUp() {
        assertThat(WorkerAccountActionCooldownState.of(60, 1001, 1000).remainingSeconds()).isEqualTo(1);
        assertThat(WorkerAccountActionCooldownState.of(0, 1001, 1000).remainingSeconds()).isZero();
        assertThat(WorkerAccountActionCooldownState.of(60, 1000, 1000).availableAt()).isNull();
        var disabled = WorkerAccountActionCooldownState.of(false, 180, 181000, 1000);
        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.durationSeconds()).isEqualTo(180);
        assertThat(disabled.remainingSeconds()).isZero();
        assertThat(disabled.availableAt()).isNull();
        assertThat(WorkerAccountActionCooldownState.of(true, 0, 1001, 1000).enabled()).isFalse();
    }

    private void authenticate(String... roles) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "specialist", "unused", Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()));
    }
}
