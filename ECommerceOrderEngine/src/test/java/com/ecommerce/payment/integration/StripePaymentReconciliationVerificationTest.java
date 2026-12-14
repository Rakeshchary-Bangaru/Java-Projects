
package com.ecommerce.payment.integration;

import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripePaymentReconciliationVerificationTest {

    private static final String SESSION_ID = "cs_test_123";
    private static final String ATTEMPT_ID = "ATT-001";
    private static final long ORDER_ID = 1001L;
    private static final long AMOUNT = 200000L;

    @Mock
    private StripeSessionLookup sessionLookup;

    @Mock
    private Session session;

    private StripePaymentReconciliationGateway gateway;

    @BeforeEach
    void setUp() {
        gateway = new StripePaymentReconciliationGateway(
                sessionLookup
        );
    }

    private ReconciliationResult reconcile() {
        return gateway.reconcile(
                ATTEMPT_ID,
                SESSION_ID,
                ORDER_ID,
                AMOUNT,
                "INR"
        );
    }

    private void stubSessionIdentity() throws StripeException {
        when(sessionLookup.retrieve(SESSION_ID))
                .thenReturn(session);

        when(session.getId())
                .thenReturn(SESSION_ID);
    }

    private void stubValidMetadata() {
        when(session.getMetadata()).thenReturn(
                Map.of(
                        "attemptId", ATTEMPT_ID,
                        "orderId", String.valueOf(ORDER_ID)
                )
        );
    }

    @Test
    void shouldFindMatchingStripeSession()
            throws StripeException {

        stubSessionIdentity();
        stubValidMetadata();

        when(session.getAmountTotal())
                .thenReturn(AMOUNT);

        when(session.getCurrency())
                .thenReturn("inr");

        when(session.getMode())
                .thenReturn("payment");

        ReconciliationResult result = reconcile();

        assertEquals(
                ReconciliationOutcome.FOUND,
                result.outcome()
        );

        assertEquals(
                SESSION_ID,
                result.providerOrderId()
        );

        verify(sessionLookup).retrieve(SESSION_ID);
    }

    @Test
    void shouldRejectSessionBelongingToAnotherOrder()
            throws StripeException {

        stubSessionIdentity();

        when(session.getMetadata()).thenReturn(
                Map.of(
                        "attemptId", ATTEMPT_ID,
                        "orderId", "9999"
                )
        );

        ReconciliationResult result = reconcile();

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                result.outcome()
        );

        verify(session, never()).getAmountTotal();
    }

    @Test
    void shouldRejectIncorrectAmount()
            throws StripeException {

        stubSessionIdentity();
        stubValidMetadata();

        when(session.getAmountTotal())
                .thenReturn(100L);

        ReconciliationResult result = reconcile();

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                result.outcome()
        );
    }

    @Test
    void shouldRejectIncorrectCurrency()
            throws StripeException {

        stubSessionIdentity();
        stubValidMetadata();

        when(session.getAmountTotal())
                .thenReturn(AMOUNT);

        when(session.getCurrency())
                .thenReturn("usd");

        ReconciliationResult result = reconcile();

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                result.outcome()
        );
    }

    @Test
    void shouldRejectMissingMetadata()
            throws StripeException {

        stubSessionIdentity();

        // An unstubbed mock returns null metadata.
        ReconciliationResult result = reconcile();

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                result.outcome()
        );

        verify(session, never()).getAmountTotal();
    }

    @Test
    void shouldHandleStripeApiException()
            throws StripeException {

        StripeException exception =
                mock(StripeException.class);

        when(sessionLookup.retrieve(SESSION_ID))
                .thenThrow(exception);

        ReconciliationResult result = reconcile();

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                result.outcome()
        );

        assertNull(result.providerOrderId());
    }
}
