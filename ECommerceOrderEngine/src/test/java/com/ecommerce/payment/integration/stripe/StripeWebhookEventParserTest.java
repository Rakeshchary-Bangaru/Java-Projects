
package com.ecommerce.payment.integration.stripe;

import com.ecommerce.payment.integration.*;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.stripe.model.Event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripeWebhookEventParserTest {

    @Mock
    private StripeWebhookVerifier verifier;

    @Mock
    private Event verifiedEvent;

    private StripeWebhookEventParser parser;

    @BeforeEach
    void setUp() {
        parser = new StripeWebhookEventParser(
                verifier,
                new JsonMapper()
        );
    }

    private byte[] payload(
            String eventType,
            String paymentStatus) {

        String json = """
                {
                  "id": "evt_test_123",
                  "type": "%s",
                  "data": {
                    "object": {
                      "object": "checkout.session",
                      "id": "cs_test_123",
                      "mode": "payment",
                      "payment_status": "%s",
                      "payment_intent": "pi_test_123",
                      "amount_total": 200000,
                      "currency": "inr",
                      "metadata": {
                        "attemptId": "ATT-001",
                        "orderId": "1001"
                      }
                    }
                  }
                }
                """.formatted(eventType, paymentStatus);

        return json.getBytes(StandardCharsets.UTF_8);
    }

    private void stubVerifiedEvent(String type) {

        when(verifier.verify(anyString(), eq("signature")))
                .thenReturn(verifiedEvent);

        when(verifiedEvent.getId())
                .thenReturn("evt_test_123");

        when(verifiedEvent.getType())
                .thenReturn(type);
    }

    @Test
    void shouldParsePaidCheckoutSession() {

        stubVerifiedEvent("checkout.session.completed");

        VerifiedPaymentEvent result =
                parser.parseCapturedPayment(
                        payload("checkout.session.completed", "paid"),
                        "signature"
                );

        assertEquals(PaymentProvider.STRIPE, result.provider());
        assertEquals("cs_test_123", result.providerOrderId());
        assertEquals("pi_test_123", result.providerPaymentId());
        assertEquals(200000L, result.amountMinor());
        assertEquals("INR", result.currency());
        assertEquals(PaymentStatus.CAPTURED, result.paymentStatus());
    }

    @Test
    void shouldParseSuccessfulAsyncPayment() {

        stubVerifiedEvent(
                "checkout.session.async_payment_succeeded"
        );

        VerifiedPaymentEvent result =
                parser.parseCapturedPayment(
                        payload(
                                "checkout.session.async_payment_succeeded",
                                "paid"
                        ),
                        "signature"
                );

        assertEquals(PaymentStatus.CAPTURED, result.paymentStatus());
    }

    @Test
    void shouldRejectUnpaidCheckout() {

        stubVerifiedEvent("checkout.session.completed");

        assertThrows(
                IllegalStateException.class,
                () -> parser.parseCapturedPayment(
                        payload("checkout.session.completed", "unpaid"),
                        "signature"
                )
        );
    }

    @Test
    void shouldRejectUnsupportedEvent() {

        stubVerifiedEvent("checkout.session.expired");

        assertThrows(
                IllegalArgumentException.class,
                () -> parser.parseCapturedPayment(
                        payload("checkout.session.expired", "unpaid"),
                        "signature"
                )
        );
    }

    @Test
    void shouldRejectInvalidSignature() {

        when(verifier.verify(anyString(), eq("bad-signature")))
                .thenThrow(new SecurityException(
                        "Invalid Stripe signature"
                ));

        assertThrows(
                SecurityException.class,
                () -> parser.parseCapturedPayment(
                        payload("checkout.session.completed", "paid"),
                        "bad-signature"
                )
        );
    }
}
