package com.hunt.otziv.p_products.worker_flow.service;

import com.hunt.otziv.p_products.worker_flow.model.WorkerFlowLock;
import com.hunt.otziv.p_products.worker_flow.repository.WorkerFlowLockRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkerFlowLockServiceTest {

    @Mock
    private WorkerFlowLockRepository repository;

    @Test
    void syncPublicationLockClearsLockWhenFlowOrdersAreDone() {
        WorkerFlowLockService service = service();

        boolean locked = service.syncPublicationLock("worker:88", 88L, false, false);

        assertFalse(locked);
        verify(repository).deleteByLockKey("worker:88");
        verifyNoMoreInteractions(repository);
    }

    @Test
    void syncPublicationLockCreatesPersistentLockForStaleOrders() {
        WorkerFlowLockService service = service();
        ArgumentCaptor<WorkerFlowLock> lockCaptor = ArgumentCaptor.forClass(WorkerFlowLock.class);

        when(repository.findById("worker:88")).thenReturn(Optional.empty());

        boolean locked = service.syncPublicationLock("worker:88", 88L, true, true);

        assertTrue(locked);
        verify(repository).save(lockCaptor.capture());
        assertEquals("worker:88", lockCaptor.getValue().getLockKey());
        assertEquals(88L, lockCaptor.getValue().getWorkerId());
    }

    @Test
    void syncPublicationLockKeepsExistingLockUntilFlowOrdersAreDone() {
        WorkerFlowLockService service = service();

        when(repository.existsById("worker:88")).thenReturn(true);

        boolean locked = service.syncPublicationLock("worker:88", 88L, true, false);

        assertTrue(locked);
        verify(repository).existsById("worker:88");
        verify(repository, never()).save(org.mockito.ArgumentMatchers.any());
        verify(repository, never()).deleteByLockKey(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void syncPublicationLockLeavesFreshFlowUnlockedWithoutExistingLock() {
        WorkerFlowLockService service = service();

        when(repository.existsById("worker:88")).thenReturn(false);

        boolean locked = service.syncPublicationLock("worker:88", 88L, true, false);

        assertFalse(locked);
        verify(repository).existsById("worker:88");
    }

    @Test
    void syncPublicationLockUpdatesExistingLockWorkerId() {
        WorkerFlowLockService service = service();
        WorkerFlowLock existingLock = WorkerFlowLock.builder()
                .lockKey("worker:88")
                .workerId(77L)
                .build();

        when(repository.findById("worker:88")).thenReturn(Optional.of(existingLock));

        boolean locked = service.syncPublicationLock("worker:88", 88L, true, true);

        assertTrue(locked);
        assertEquals(88L, existingLock.getWorkerId());
        verify(repository).save(existingLock);
    }

    @Test
    void drainedGenerationIsClearedEvenWhenFreshOrdersAlreadyArrived() {
        WorkerFlowLockService service = service();
        WorkerFlowLock oldGeneration = WorkerFlowLock.builder()
                .lockKey("worker:88")
                .workerId(88L)
                .generationOrderIds(Set.of(10L))
                .build();
        when(repository.findByLockKeyForUpdate("worker:88")).thenReturn(Optional.of(oldGeneration));

        boolean locked = service.syncPublicationLock(
                "worker:88",
                88L,
                true,
                false,
                Set.of(11L)
        );

        assertFalse(locked);
        verify(repository).delete(oldGeneration);
        verify(repository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void legacyStickyLockIsSeededFromCurrentCanonicalGeneration() {
        WorkerFlowLockService service = service();
        WorkerFlowLock legacyLock = WorkerFlowLock.builder()
                .lockKey("worker:88")
                .workerId(88L)
                .generationOrderIds(Set.of())
                .build();
        when(repository.findByLockKeyForUpdate("worker:88")).thenReturn(Optional.of(legacyLock));

        boolean locked = service.syncPublicationLock(
                "worker:88",
                88L,
                true,
                false,
                Set.of(11L, 12L)
        );

        assertTrue(locked);
        assertEquals(Set.of(11L, 12L), legacyLock.getGenerationOrderIds());
        verify(repository).save(legacyLock);
        verify(repository, never()).delete(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void stickyLockTracksOnlyOrdersFromTheTriggerGeneration() {
        WorkerFlowLockService service = service();
        WorkerFlowLock inserted = WorkerFlowLock.builder()
                .lockKey("worker:88")
                .workerId(88L)
                .generationOrderIds(new java.util.LinkedHashSet<>())
                .build();
        when(repository.insertIfAbsent(
                org.mockito.ArgumentMatchers.eq("worker:88"),
                org.mockito.ArgumentMatchers.eq(88L),
                org.mockito.ArgumentMatchers.any()
        )).thenReturn(1);
        when(repository.findByLockKeyForUpdate("worker:88")).thenReturn(Optional.of(inserted));

        boolean locked = service.syncPublicationLock(
                "worker:88",
                88L,
                true,
                true,
                Set.of(12L, 10L)
        );

        assertTrue(locked);
        verify(repository).save(inserted);
        assertEquals(Set.of(10L, 12L), inserted.getGenerationOrderIds());
    }

    private WorkerFlowLockService service() {
        return new WorkerFlowLockService(repository);
    }
}
