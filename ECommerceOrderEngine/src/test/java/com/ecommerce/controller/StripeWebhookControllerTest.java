
package com.ecommerce.controller;

import com.ecommerce.payment.integration.*;
import com.ecommerce.payment.integration.stripe.*;
import com.ecommerce.service.PaymentWebhookCoordinator;
import com.stripe.model.Event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripeWebhookControllerTest {

    @Mock
    private StripeWebhookVerifier verifier;

    @Mock
    private StripeWebhookEventParser parser;

    @Mock
    private PaymentWebhookCoordinator coordinator;

    @Mock
    private Event stripeEvent;

    private StripeWebhookController controller;

    private byte[] payload;

    @BeforeEach
    void setUp() {
        controller = new StripeWebhookController(
                verifier,
                parser,
                coordinator,
                new JsonMapper()
        );

        payload = """
                {
                  "data": {
                    "object": {
                      "payment_status": "paid"
                    }
                  }
                }
                """.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void shouldAcceptValidCapturedPayment() {

        when(verifier.verify(anyString(), eq("valid")))
                .thenReturn(stripeEvent);

        when(stripeEvent.getType())
                .thenReturn("checkout.session.completed");

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.STRIPE,
                "evt_123",
                "checkout.session.completed",
                "cs_test_123",
                "pi_test_123",
                200000L,
                "INR",
                PaymentStatus.CAPTURED
        );

        when(parser.parseCapturedPayment(
                same(payload), eq("valid")
        )).thenReturn(event);

        ResponseEntity<Void> response =
                controller.receive(payload, "valid");

        assertEquals(200, response.getStatusCode().value());
        verify(coordinator).processCapturedPayment(event);
    }

    @Test
    void shouldRejectInvalidSignature() {

        when(verifier.verify(anyString(), eq("invalid")))
                .thenThrow(new SecurityException(
                        "Invalid signature"
                ));

        ResponseEntity<Void> response =
                controller.receive(payload, "invalid");

        assertEquals(400, response.getStatusCode().value());

        verifyNoInteractions(parser, coordinator);
    }

    @Test
    void shouldAcknowledgeIrrelevantEvent() {

        when(verifier.verify(anyString(), eq("valid")))
                .thenReturn(stripeEvent);

        when(stripeEvent.getType())
                .thenReturn("customer.created");

        ResponseEntity<Void> response =
                controller.receive(payload, "valid");

        assertEquals(200, response.getStatusCode().value());

        verifyNoInteractions(parser, coordinator);
    }

    @Test
    void shouldReturn503OnProcessingFailure() {

        when(verifier.verify(anyString(), eq("valid")))
                .thenReturn(stripeEvent);

        when(stripeEvent.getType())
                .thenReturn("checkout.session.completed");

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.STRIPE,
                "evt_456",
                "checkout.session.completed",
                "cs_test_456",
                "pi_test_456",
                200000L,
                "INR",
                PaymentStatus.CAPTURED
        );

        when(parser.parseCapturedPayment(
                same(payload), eq("valid")
        )).thenReturn(event);

        doThrow(new IllegalStateException(
                "Database unavailable"
        )).when(coordinator).processCapturedPayment(event);

        ResponseEntity<Void> response =
                controller.receive(payload, "valid");

        assertEquals(503, response.getStatusCode().value());
    }
}
