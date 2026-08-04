package com.hunt.otziv.manager_control.service;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.springframework.core.Ordered;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Cooperative transaction fence for an asynchronous manager-control refresh.
 * Synchronous callers do not install a guard and retain their existing path.
 */
final class ManagerControlRefreshFence {

    private static final ThreadLocal<BooleanSupplier> ACTIVE_GUARD = new ThreadLocal<>();

    private ManagerControlRefreshFence() {
    }

    static <T> T within(BooleanSupplier guard, Supplier<T> operation) {
        BooleanSupplier previous = ACTIVE_GUARD.get();
        ACTIVE_GUARD.set(guard);
        try {
            assertOwned(guard);
            return operation.get();
        } finally {
            if (previous == null) {
                ACTIVE_GUARD.remove();
            } else {
                ACTIVE_GUARD.set(previous);
            }
        }
    }

    static void registerBeforeCommit() {
        BooleanSupplier guard = ACTIVE_GUARD.get();
        if (guard == null) {
            return;
        }
        assertOwned(guard);
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Refresh fence requires an active transaction");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public int getOrder() {
                return Ordered.HIGHEST_PRECEDENCE;
            }

            @Override
            public void beforeCommit(boolean readOnly) {
                assertOwned(guard);
            }
        });
    }

    private static void assertOwned(BooleanSupplier guard) {
        if (guard == null || !guard.getAsBoolean()) {
            throw new LeaseLostException();
        }
    }

    static final class LeaseLostException extends RuntimeException {
        LeaseLostException() {
            super("Manager-control refresh lease is no longer safely owned");
        }
    }
}
