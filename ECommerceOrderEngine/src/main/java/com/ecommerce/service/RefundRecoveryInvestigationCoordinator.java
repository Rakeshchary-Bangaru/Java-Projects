
package com.ecommerce.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefundRecoveryInvestigationCoordinator {

    private final RefundRecoveryAttemptSnapshotService snapshotService;
    private final RefundRecoveryInvestigationService investigationService;

    public RefundRecoveryInvestigationCoordinator(
            RefundRecoveryAttemptSnapshotService snapshotService,
            RefundRecoveryInvestigationService investigationService
    ) {
        this.snapshotService = snapshotService;
        this.investigationService = investigationService;
    }

    /*
     * No parent transaction is allowed.
     *
     * 1. Read local MySQL records in a short transaction.
     * 2. Complete that transaction.
     * 3. Fetch Razorpay refund pages.
     * 4. Produce a read-only investigation report.
     */
    @Transactional(propagation = Propagation.NEVER)
    public RefundRecoveryInvestigationService.InvestigationReport
    investigateAttempt(long attemptId) {

        var snapshot = snapshotService.load(attemptId);

        return investigationService.investigate(
                snapshot.providerPaymentId(),
                snapshot.localRefunds()
        );
    }
}
