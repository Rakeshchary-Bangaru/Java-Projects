
package com.ecommerce.service;

import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RefundRecoveryCorrelationServiceTest {

    private final RefundRecoveryCorrelationService service =
            new RefundRecoveryCorrelationService();

    private VerifiedRefundSnapshot provider(
            String refundId,
            long amount
    ) {
        return new VerifiedRefundSnapshot(
                refundId,
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                amount,
                "INR"
        );
    }

    private RefundRecoveryCorrelationService.LocalRefundReference
    local(String refundId, String providerId, long amount) {

        return new RefundRecoveryCorrelationService
                .LocalRefundReference(
                refundId,
                providerId,
                "pay_test_123",
                amount,
                "INR"
        );
    }

    @Test
    void shouldVerifyExistingRefundByProviderIdAndDetails() {

        var result = service.correlate(
                List.of(provider("rfnd_123", 29900L)),
                List.of(local(
                        "local-123",
                        "rfnd_123",
                        29900L
                ))
        );

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .VERIFIED_EXISTING,
                result.get(0).decision()
        );

        assertEquals(
                "local-123",
                result.get(0).localRefundId()
        );
    }

    @Test
    void shouldNotMatchUnknownRefundOnlyByAmount() {

        var result = service.correlate(
                List.of(provider("rfnd_unknown", 29900L)),
                List.of(local(
                        "local-unknown",
                        null,
                        29900L
                ))
        );

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .UNMATCHED_PROVIDER,
                result.get(0).decision()
        );

        assertNull(result.get(0).localRefundId());
    }

    @Test
    void shouldFlagAmountMismatchForExistingRefund() {

        var result = service.correlate(
                List.of(provider("rfnd_123", 39900L)),
                List.of(local(
                        "local-123",
                        "rfnd_123",
                        29900L
                ))
        );

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .CONFLICT_REQUIRES_INVESTIGATION,
                result.get(0).decision()
        );
    }

    @Test
    void shouldRejectDuplicateProviderRefundIds() {

        assertThrows(
                IllegalStateException.class,
                () -> service.correlate(
                        List.of(
                                provider("rfnd_123", 29900L),
                                provider("rfnd_123", 29900L)
                        ),
                        List.of()
                )
        );
    }


    @Test
    void shouldIdentifyCandidateUsingExplicitProviderNotes() {

        var provider = new VerifiedRefundSnapshot(
                "rfnd_recovered",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                "local-unknown"
        );

        var result = service.correlate(
                List.of(provider),
                List.of(local(
                        "local-unknown",
                        null,
                        29900L
                ))
        );

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .EXPLICIT_REFERENCE_CANDIDATE,
                result.get(0).decision()
        );

        assertEquals(
                "local-unknown",
                result.get(0).localRefundId()
        );
    }

    @Test
    void shouldRejectConflictingProviderNotes() {

        var provider = new VerifiedRefundSnapshot(
                "rfnd_existing",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                "different-local-refund"
        );

        var result = service.correlate(
                List.of(provider),
                List.of(local(
                        "local-existing",
                        "rfnd_existing",
                        29900L
                ))
        );

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .CONFLICT_REQUIRES_INVESTIGATION,
                result.get(0).decision()
        );
    }

    @Test
    void shouldRejectCandidateWithDifferentAmount() {

        var provider = new VerifiedRefundSnapshot(
                "rfnd_recovered",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                39900L,
                "INR",
                "local-unknown"
        );

        var result = service.correlate(
                List.of(provider),
                List.of(local(
                        "local-unknown",
                        null,
                        29900L
                ))
        );

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .CONFLICT_REQUIRES_INVESTIGATION,
                result.get(0).decision()
        );
    }

    @Test
    void shouldNotTrustUnknownLocalRefundReference() {

        var provider = new VerifiedRefundSnapshot(
                "rfnd_external",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                "local-not-in-database"
        );

        var result = service.correlate(
                List.of(provider),
                List.of(local(
                        "local-unknown",
                        null,
                        29900L
                ))
        );

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .UNMATCHED_PROVIDER,
                result.get(0).decision()
        );

        assertNull(result.get(0).localRefundId());
    }



    @Test
    void shouldRejectTwoProviderRefundsClaimingSameLocalRefund() {

        var first = new VerifiedRefundSnapshot(
                "rfnd_first",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                "local-123"
        );

        var second = new VerifiedRefundSnapshot(
                "rfnd_second",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                "local-123"
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.correlate(
                        List.of(first, second),
                        List.of(local(
                                "local-123",
                                null,
                                29900L
                        ))
                )
        );
    }

    @Test
    void shouldRejectCollisionBetweenSavedIdAndProviderNotes() {

        var existing = new VerifiedRefundSnapshot(
                "rfnd_existing",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR"
        );

        var conflicting = new VerifiedRefundSnapshot(
                "rfnd_conflicting",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                "local-123"
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.correlate(
                        List.of(existing, conflicting),
                        List.of(local(
                                "local-123",
                                "rfnd_existing",
                                29900L
                        ))
                )
        );
    }

    @Test
    void shouldAllowDifferentProviderRefundsForDifferentLocalRefunds() {

        var first = new VerifiedRefundSnapshot(
                "rfnd_first",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                "local-first"
        );

        var second = new VerifiedRefundSnapshot(
                "rfnd_second",
                "pay_test_123",
                RefundStatus.PENDING,
                29900L,
                "INR",
                "local-second"
        );

        var results = service.correlate(
                List.of(first, second),
                List.of(
                        local("local-first", null, 29900L),
                        local("local-second", null, 29900L)
                )
        );

        assertEquals(2, results.size());

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .EXPLICIT_REFERENCE_CANDIDATE,
                results.get(0).decision()
        );

        assertEquals(
                RefundRecoveryCorrelationService.MatchDecision
                        .EXPLICIT_REFERENCE_CANDIDATE,
                results.get(1).decision()
        );

        assertNotEquals(
                results.get(0).localRefundId(),
                results.get(1).localRefundId()
        );
    }

}
