package com.hunt.otziv.p_products.worker_flow.repository;

import com.hunt.otziv.p_products.worker_flow.model.WorkerFlowLock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.time.LocalDateTime;

public interface WorkerFlowLockRepository extends JpaRepository<WorkerFlowLock, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT DISTINCT flowLock FROM WorkerFlowLock flowLock LEFT JOIN FETCH flowLock.generationOrderIds WHERE flowLock.lockKey = :lockKey")
    Optional<WorkerFlowLock> findByLockKeyForUpdate(@Param("lockKey") String lockKey);

    @Modifying
    @Query(value = """
            INSERT IGNORE INTO worker_flow_locks (
                lock_key, worker_id, locked_at, updated_at
            ) VALUES (
                :lockKey, :workerId, :now, :now
            )
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("lockKey") String lockKey,
            @Param("workerId") Long workerId,
            @Param("now") LocalDateTime now
    );

    @Modifying
    @Query("DELETE FROM WorkerFlowLock flowLock WHERE flowLock.lockKey = :lockKey")
    int deleteByLockKey(@Param("lockKey") String lockKey);
}
