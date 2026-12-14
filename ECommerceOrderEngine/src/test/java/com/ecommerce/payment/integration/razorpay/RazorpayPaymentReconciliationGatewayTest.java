
package com.ecommerce.payment.integration.razorpay;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.ReconciliationOutcome;
import com.ecommerce.payment.integration.ReconciliationResult;

import com.razorpay.Order;
import com.razorpay.RazorpayException;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RazorpayPaymentReconciliationGatewayTest {

    private static final String ATTEMPT_ID =
            "550e8400-e29b-41d4-a716-446655440000";

    private static final String PROVIDER_ORDER_ID =
            "order_test_123";

    private static final long ORDER_ID = 1001L;
    private static final long AMOUNT = 200000L;

    @Mock
    private RazorpayOrderLookup orderLookup;

    private RazorpayPaymentReconciliationGateway gateway;

    @BeforeEach
    void setUp() {
        gateway = new RazorpayPaymentReconciliationGateway(
                orderLookup
        );
    }

    private ReconciliationResult reconcile()
    {
        return gateway.reconcile(
                ATTEMPT_ID,
                PROVIDER_ORDER_ID,
                ORDER_ID,
                AMOUNT,
                "INR"
        );
    }

    private JSONObject validOrderJson() throws Exception {
        JSONObject notes = new JSONObject();
        notes.put("attemptId", ATTEMPT_ID);
        notes.put("orderId", String.valueOf(ORDER_ID));

        JSONObject json = new JSONObject();
        json.put("id", PROVIDER_ORDER_ID);
        json.put("amount", AMOUNT);
        json.put("currency", "INR");
        json.put("receipt", "pa-" + ATTEMPT_ID);
        json.put("notes", notes);
        json.put("status", "created");

        return json;
    }

    private void stubOrder(JSONObject json)
            throws Exception {

        when(orderLookup.retrieve(PROVIDER_ORDER_ID))
                .thenReturn(new Order(json));
    }

    @Test
    void shouldReturnRazorpayProvider() throws Exception{
        assertEquals(
                PaymentProvider.RAZORPAY,
                gateway.provider()
        );
    }

    @Test
    void shouldFindMatchingRazorpayOrder()
            throws Exception {

        stubOrder(validOrderJson());

        ReconciliationResult result = reconcile();

        assertEquals(
                ReconciliationOutcome.FOUND,
                result.outcome()
        );

        assertEquals(
                PROVIDER_ORDER_ID,
                result.providerOrderId()
        );
    }

    @Test
    void shouldRejectIncorrectAmount()
            throws Exception {

        JSONObject json = validOrderJson();
        json.put("amount", 100L);

        stubOrder(json);

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                reconcile().outcome()
        );
    }

    @Test
    void shouldRejectIncorrectCurrency()
            throws Exception {

        JSONObject json = validOrderJson();
        json.put("currency", "USD");

        stubOrder(json);

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                reconcile().outcome()
        );
    }

    @Test
    void shouldRejectAnotherPaymentAttempt()
            throws Exception {

        JSONObject json = validOrderJson();
        json.put("receipt", "pa-another-attempt");

        stubOrder(json);

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                reconcile().outcome()
        );
    }

    @Test
    void shouldRejectIncorrectOrderNotes()
            throws Exception {

        JSONObject json = validOrderJson();

        JSONObject notes = new JSONObject();
        notes.put("attemptId", ATTEMPT_ID);
        notes.put("orderId", "9999");

        json.put("notes", notes);

        stubOrder(json);

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                reconcile().outcome()
        );
    }

    @Test
    void shouldReturnInconclusiveForMissingProviderId() {

        ReconciliationResult result = gateway.reconcile(
                ATTEMPT_ID,
                null,
                ORDER_ID,
                AMOUNT,
                "INR"
        );

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                result.outcome()
        );

        verifyNoInteractions(orderLookup);
    }

    @Test
    void shouldHandleProviderLookupFailure()
            throws RazorpayException {

        when(orderLookup.retrieve(PROVIDER_ORDER_ID))
                .thenThrow(
                        new IllegalStateException(
                                "Razorpay unavailable"
                        )
                );

        assertEquals(
                ReconciliationOutcome.INCONCLUSIVE,
                reconcile().outcome()
        );
    }
}
