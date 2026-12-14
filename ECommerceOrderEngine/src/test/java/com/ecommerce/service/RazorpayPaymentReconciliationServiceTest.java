
package com.ecommerce.service;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.VerifiedPaymentEvent;
import com.razorpay.Payment;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RazorpayPaymentReconciliationServiceTest {

    private static final long ORDER_ID = 1795499854873L;
    private static final String PAYMENT_ID =
            "pay_U3uEh3wOALxXwe";
    private static final String PROVIDER_ORDER_ID =
            "order_U3uB3bXNmxaj7v";

    private VerifiedPaymentReconciliationService databaseService;
    private RazorpayPaymentReconciliationService service;

    @BeforeEach
    void setUp() {
        databaseService =
                mock(VerifiedPaymentReconciliationService.class);

        service = spy(new RazorpayPaymentReconciliationService(
                "rzp_test_example",
                "test-secret-placeholder",
                databaseService
        ));
    }

    private void mockPayment(
            String providerOrder,
            String status,
            long amount,
            String currency,
            boolean captured) throws Exception {

        Payment payment = mock(Payment.class);

        doReturn(PAYMENT_ID).when(payment).get("id");
        doReturn(providerOrder).when(payment).get("order_id");
        doReturn(status).when(payment).get("status");
        doReturn(currency).when(payment).get("currency");

        JSONObject json = new JSONObject()
                .put("amount", amount)
                .put("captured", captured);

        when(payment.toJson()).thenReturn(json);

        doReturn(payment)
                .when(service).fetchPayment(PAYMENT_ID);
    }

    @Test
    void validCapturedPaymentIsReconciled() throws Exception {
        mockPayment(
                PROVIDER_ORDER_ID,
                "captured",
                699900L,
                "INR",
                true
        );

        service.reconcile(ORDER_ID, PAYMENT_ID);

        var captor = org.mockito.ArgumentCaptor
                .forClass(VerifiedPaymentEvent.class);

        verify(databaseService).applyCapturedPayment(
                eq(ORDER_ID),
                captor.capture()
        );

        VerifiedPaymentEvent verified = captor.getValue();

        assertEquals(PaymentProvider.RAZORPAY,
                verified.provider());
        assertEquals(PaymentStatus.CAPTURED,
                verified.paymentStatus());
        assertEquals(PROVIDER_ORDER_ID,
                verified.providerOrderId());
        assertEquals(PAYMENT_ID,
                verified.providerPaymentId());
        assertEquals(699900L, verified.amountMinor());
        assertEquals("INR", verified.currency());
    }

    @Test
    void paymentNotCapturedIsRejected() throws Exception {
        mockPayment(
                PROVIDER_ORDER_ID,
                "authorized",
                699900L,
                "INR",
                false
        );

        assertThrows(IllegalStateException.class,
                () -> service.reconcile(ORDER_ID, PAYMENT_ID));

        verifyNoInteractions(databaseService);
    }

    @Test
    void capturedFlagFalseIsRejected() throws Exception {
        mockPayment(
                PROVIDER_ORDER_ID,
                "captured",
                699900L,
                "INR",
                false
        );

        assertThrows(IllegalStateException.class,
                () -> service.reconcile(ORDER_ID, PAYMENT_ID));

        verifyNoInteractions(databaseService);
    }

    @Test
    void zeroAmountIsRejected() throws Exception {
        mockPayment(
                PROVIDER_ORDER_ID,
                "captured",
                0L,
                "INR",
                true
        );

        assertThrows(IllegalStateException.class,
                () -> service.reconcile(ORDER_ID, PAYMENT_ID));

        verifyNoInteractions(databaseService);
    }

    @Test
    void unsupportedCurrencyIsRejected() throws Exception {
        mockPayment(
                PROVIDER_ORDER_ID,
                "captured",
                699900L,
                "USD",
                true
        );

        assertThrows(IllegalStateException.class,
                () -> service.reconcile(ORDER_ID, PAYMENT_ID));

        verifyNoInteractions(databaseService);
    }

    @Test
    void missingProviderOrderIsRejected() throws Exception {
        mockPayment(
                "",
                "captured",
                699900L,
                "INR",
                true
        );

        assertThrows(IllegalStateException.class,
                () -> service.reconcile(ORDER_ID, PAYMENT_ID));

        verifyNoInteractions(databaseService);
    }

    @Test
    void invalidPaymentIdIsRejectedBeforeApiCall() {
        assertThrows(IllegalArgumentException.class,
                () -> service.reconcile(ORDER_ID, "invalid"));

        verifyNoInteractions(databaseService);
    }

    @Test
    void invalidOrderIdIsRejectedBeforeApiCall() {
        assertThrows(IllegalArgumentException.class,
                () -> service.reconcile(0L, PAYMENT_ID));

        verifyNoInteractions(databaseService);
    }

    @Test
    void liveCredentialsAreRejected() {
        var liveService =
                new RazorpayPaymentReconciliationService(
                        "rzp_live_example",
                        "live-secret-placeholder",
                        databaseService
                );

        assertThrows(IllegalStateException.class,
                () -> liveService.reconcile(ORDER_ID, PAYMENT_ID));

        verifyNoInteractions(databaseService);
    }
}
