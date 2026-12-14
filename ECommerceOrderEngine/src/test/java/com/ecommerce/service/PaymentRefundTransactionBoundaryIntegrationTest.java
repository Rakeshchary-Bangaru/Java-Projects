
package com.ecommerce.service;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class PaymentRefundTransactionBoundaryIntegrationTest {

    @Autowired
    private PaymentRefundCoordinator coordinator;

    @Autowired
    private PaymentRefundReconciliationService reconciliationService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private RefundRecoveryInvestigationCoordinator
            investigationCoordinator;

    /*
     * TEST 1
     *
     * The refund submission coordinator must
     * reject execution inside an active transaction.
     *
     * This is a real Spring proxy test,
     * not an annotation reflection test.
     */
    @Test
    void shouldRejectRefundSubmissionInsideTransaction() {

        assertThrows(
                IllegalTransactionStateException.class,
                () -> transactionTemplate.executeWithoutResult(
                        status -> {

                            assertTrue(
                                    TransactionSynchronizationManager
                                            .isActualTransactionActive()
                            );

                            coordinator.submitRefund(
                                    "refund-transaction-test"
                            );
                        }
                )
        );
    }

    /*
     * TEST 2
     *
     * Razorpay reconciliation also performs HTTP
     * operations and must not run while holding
     * a database transaction.
     */
    @Test
    void shouldRejectRefundReconciliationInsideTransaction() {

        assertThrows(
                IllegalTransactionStateException.class,
                () -> transactionTemplate.executeWithoutResult(
                        status -> {

                            assertTrue(
                                    TransactionSynchronizationManager
                                            .isActualTransactionActive()
                            );

                            reconciliationService.reconcileKnownRefund(
                                    "refund-transaction-test"
                            );
                        }
                )
        );
    }


    @Test
    void shouldRejectRecoveryInvestigationInsideTransaction() {

        assertThrows(
                IllegalTransactionStateException.class,
                () -> transactionTemplate.executeWithoutResult(
                        status -> {

                            assertTrue(
                                    TransactionSynchronizationManager
                                            .isActualTransactionActive()
                            );

                            investigationCoordinator.investigateAttempt(42L);
                        }
                )
        );
    }

    @Test
    void shouldRejectInvalidAttemptBeforeInvestigation() {

        /*
         * Called outside a transaction.
         *
         * A negative attempt ID must be rejected
         * before any database or provider lookup.
         */
        assertFalse(
                TransactionSynchronizationManager
                        .isActualTransactionActive()
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> investigationCoordinator.investigateAttempt(-1L)
        );
    }

}
