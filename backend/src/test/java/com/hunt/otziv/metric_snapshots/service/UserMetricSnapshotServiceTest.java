package com.hunt.otziv.metric_snapshots.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hunt.otziv.metric_snapshots.model.UserMetricSnapshot;
import com.hunt.otziv.metric_snapshots.repository.UserMetricSnapshotRepository;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.services.service.UserService;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class UserMetricSnapshotServiceTest {

    private final UserMetricSnapshotRepository repository = mock(UserMetricSnapshotRepository.class);
    private final UserService userService = mock(UserService.class);
    private final UserMetricSnapshotService service = new UserMetricSnapshotService(repository, userService);
    private final Principal principal = () -> "worker";

    @Test
    void readOnlyDeltasNeverCreateMissingBaseline() {
        User user = User.builder().id(7L).username("worker").build();
        when(userService.findByUserName("worker")).thenReturn(Optional.of(user));
        when(repository.findByUserIdAndPageCode(7L, UserMetricSnapshotService.PAGE_WORKER))
                .thenReturn(List.of());

        Map<String, Integer> deltas = service.deltasReadOnly(
                principal,
                UserMetricSnapshotService.PAGE_WORKER,
                List.of(new UserMetricSnapshotService.MetricValue("orders", "new", 5))
        );

        assertEquals(0, deltas.get(UserMetricSnapshotService.key("orders", "new")));
        verify(repository, never()).insertBaselineIfAbsent(
                anyLong(), anyString(), anyString(), anyString(), anyInt(), any()
        );
        verify(repository, never()).upsertSeenValue(
                anyLong(), anyString(), anyString(), anyString(), anyInt(), any()
        );
    }

    @Test
    void readOnlyDeltasUseExistingExplicitSeenBaseline() {
        User user = User.builder().id(7L).username("worker").build();
        UserMetricSnapshot snapshot = new UserMetricSnapshot();
        snapshot.setUser(user);
        snapshot.setPageCode(UserMetricSnapshotService.PAGE_WORKER);
        snapshot.setMetricSection("orders");
        snapshot.setMetricStatus("new");
        snapshot.setLastSeenValue(3);
        when(userService.findByUserName("worker")).thenReturn(Optional.of(user));
        when(repository.findByUserIdAndPageCode(7L, UserMetricSnapshotService.PAGE_WORKER))
                .thenReturn(List.of(snapshot));

        Map<String, Integer> deltas = service.deltasReadOnly(
                principal,
                UserMetricSnapshotService.PAGE_WORKER,
                List.of(new UserMetricSnapshotService.MetricValue("orders", "new", 5))
        );

        assertEquals(2, deltas.get(UserMetricSnapshotService.key("orders", "new")));
        verify(repository, never()).insertBaselineIfAbsent(
                anyLong(), anyString(), anyString(), anyString(), anyInt(), any()
        );
    }
}
