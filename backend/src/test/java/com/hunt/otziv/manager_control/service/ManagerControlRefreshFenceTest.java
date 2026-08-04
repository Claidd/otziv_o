package com.hunt.otziv.manager_control.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class ManagerControlRefreshFenceTest {

    @AfterEach
    void cleanupSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void lostLeaseFailsTheOwningTransactionBeforeCommit() {
        AtomicBoolean owned = new AtomicBoolean(true);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();

        ManagerControlRefreshFence.within(owned::get, () -> {
            ManagerControlRefreshFence.registerBeforeCommit();
            return null;
        });
        owned.set(false);

        TransactionSynchronization synchronization = TransactionSynchronizationManager
                .getSynchronizations()
                .getFirst();
        assertThatThrownBy(() -> synchronization.beforeCommit(false))
                .isInstanceOf(ManagerControlRefreshFence.LeaseLostException.class);
    }
}
