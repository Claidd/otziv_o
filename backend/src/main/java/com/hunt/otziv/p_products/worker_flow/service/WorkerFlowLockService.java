package com.hunt.otziv.p_products.worker_flow.service;

import com.hunt.otziv.p_products.worker_flow.model.WorkerFlowLock;
import com.hunt.otziv.p_products.worker_flow.repository.WorkerFlowLockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class WorkerFlowLockService {

    private final WorkerFlowLockRepository repository;

    @Transactional(readOnly = true)
    public boolean isPublicationLocked(String lockKey) {
        return lockKey != null && repository.existsById(lockKey);
    }

    @Transactional
    public boolean syncPublicationLock(
            String lockKey,
            Long workerId,
            boolean hasFlowOrders,
            boolean hasStaleOrders
    ) {
        if (!hasFlowOrders) {
            repository.deleteByLockKey(lockKey);
            return false;
        }

        if (hasStaleOrders) {
            lock(lockKey, workerId);
            return true;
        }

        return repository.existsById(lockKey);
    }

    /**
     * Generation-aware flow lock. The lock follows only the exact orders that
     * formed the stale generation. New work arriving after that generation has
     * drained cannot resurrect or prolong the old restriction.
     */
    @Transactional
    public boolean syncPublicationLock(
            String lockKey,
            Long workerId,
            boolean hasFlowOrders,
            boolean hasStaleOrders,
            Collection<Long> activeFlowOrderIds
    ) {
        Set<Long> activeIds = normalize(activeFlowOrderIds);
        if (!hasFlowOrders || activeIds.isEmpty()) {
            repository.deleteByLockKey(lockKey);
            return false;
        }

        if (hasStaleOrders) {
            // An absent-row SELECT cannot serialize two replicas reliably.
            // Atomic INSERT IGNORE establishes one durable row before either
            // replica locks and fills its generation membership.
            repository.insertIfAbsent(lockKey, workerId, java.time.LocalDateTime.now());
        }
        WorkerFlowLock existing = repository.findByLockKeyForUpdate(lockKey).orElse(null);
        if (existing != null) {
            Set<Long> generation = existing.getGenerationOrderIds() == null
                    ? Set.of()
                    : existing.getGenerationOrderIds();
            if (generation.isEmpty()) {
                // Locks created before generation membership was introduced are
                // already sticky security decisions. Seed them conservatively
                // from the current canonical flow instead of silently clearing
                // them on the first post-migration sync.
                existing.setWorkerId(workerId);
                replaceGeneration(existing, activeIds);
                repository.save(existing);
                return true;
            }
            boolean generationStillActive = generation.stream().anyMatch(activeIds::contains);
            if (generationStillActive) {
                return true;
            }
            // The old generation drained. Fresh work does not prolong it. If
            // that newer generation is independently stale, rotate membership
            // in-place to avoid delete/reinsert identity hazards in one JPA tx.
            if (hasStaleOrders) {
                existing.setWorkerId(workerId);
                existing.setLockedAt(java.time.LocalDateTime.now());
                replaceGeneration(existing, activeIds);
                repository.save(existing);
                return true;
            }
            repository.delete(existing);
            return false;
        }

        if (!hasStaleOrders) {
            return false;
        }
        throw new IllegalStateException("Worker flow lock row was not visible after atomic insert");
    }

    private void lock(String lockKey, Long workerId) {
        WorkerFlowLock lock = repository.findById(lockKey)
                .orElseGet(() -> WorkerFlowLock.builder()
                        .lockKey(lockKey)
                        .build());

        lock.setWorkerId(workerId);
        repository.save(lock);
    }

    private Set<Long> normalize(Collection<Long> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        Set<Long> result = new LinkedHashSet<>();
        values.stream()
                .filter(Objects::nonNull)
                .filter(value -> value > 0)
                .sorted()
                .forEach(result::add);
        return Set.copyOf(result);
    }

    private void replaceGeneration(WorkerFlowLock lock, Collection<Long> activeIds) {
        Set<Long> managed = lock.getGenerationOrderIds();
        if (managed == null) {
            lock.setGenerationOrderIds(new LinkedHashSet<>(activeIds));
            return;
        }
        try {
            // Hibernate's PersistentSet must stay attached so orphan rows are
            // reconciled correctly instead of replacing the collection wrapper.
            managed.clear();
            managed.addAll(activeIds);
        } catch (UnsupportedOperationException immutableDetachedValue) {
            // Builders and test fixtures may supply Set.of(...). Such detached
            // values have no persistence wrapper to preserve.
            lock.setGenerationOrderIds(new LinkedHashSet<>(activeIds));
        }
    }
}
