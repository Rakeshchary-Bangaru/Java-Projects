
package com.ecommerce.controller;

import com.ecommerce.payment.integration.*;
import com.ecommerce.payment.integration.razorpay.*;
import com.ecommerce.service.PaymentWebhookCoordinator;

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

import com.ecommerce.payment.integration.razorpay.RazorpayRefundWebhookParser;
import com.ecommerce.service.RazorpayRefundWebhookCoordinator;

@ExtendWith(MockitoExtension.class)
class RazorpayWebhookControllerTest {

    @Mock
    private RazorpayWebhookVerifier verifier;

    @Mock
    private RazorpayWebhookEventParser parser;

    @Mock
    private PaymentWebhookCoordinator coordinator;

    private final JsonMapper jsonMapper = new JsonMapper();


    @Mock
    private RazorpayRefundWebhookParser refundParser;

    @Mock
    private RazorpayRefundWebhookCoordinator refundCoordinator;


    private RazorpayWebhookController controller;

    private byte[] payload;

    @BeforeEach
    void setUp() {

        controller = new RazorpayWebhookController(
                verifier,
                parser,
                coordinator,
                jsonMapper,
                refundParser,
                refundCoordinator
        );


        payload = """
                {
                  "event": "payment.captured"
                }
                """.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void shouldAcceptValidCapturedPayment() {

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                "evt_rzp_001",
                "payment.captured",
                "order_test_123",
                "pay_test_123",
                200000L,
                "INR",
                PaymentStatus.CAPTURED
        );

        when(parser.parseCapturedPayment(
                same(payload),
                eq("valid"),
                eq("evt_rzp_001")
        )).thenReturn(event);

        ResponseEntity<Void> response = controller.receive(
                payload,
                "valid",
                "evt_rzp_001"
        );

        assertEquals(200, response.getStatusCode().value());

        verify(verifier).verify(payload, "valid");

        verify(parser).parseCapturedPayment(
                payload,
                "valid",
                "evt_rzp_001"
        );

        verify(coordinator).processCapturedPayment(event);

        verify(parser, never()).parseFailedPayment(
                any(), any(), any()
        );
    }

    @Test
    void shouldRejectInvalidSignature() {

        doThrow(new SecurityException(
                "Invalid Razorpay signature"
        )).when(verifier).verify(payload, "invalid");

        ResponseEntity<Void> response = controller.receive(
                payload,
                "invalid",
                "evt_rzp_002"
        );

        assertEquals(400, response.getStatusCode().value());

        verifyNoInteractions(parser, coordinator);
    }

    @Test
    void shouldAcknowledgeIrrelevantEvent() {

        byte[] body = """
                {
                  "event": "payment.authorized"
                }
                """.getBytes(StandardCharsets.UTF_8);

        ResponseEntity<Void> response = controller.receive(
                body,
                "valid",
                "evt_rzp_003"
        );

        assertEquals(200, response.getStatusCode().value());

        verify(verifier).verify(body, "valid");

        verifyNoInteractions(parser, coordinator);
    }

    @Test
    void shouldReturn503OnProcessingFailure() {

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                "evt_rzp_004",
                "payment.captured",
                "order_test_456",
                "pay_test_456",
                200000L,
                "INR",
                PaymentStatus.CAPTURED
        );

        when(parser.parseCapturedPayment(
                same(payload),
                eq("valid"),
                eq("evt_rzp_004")
        )).thenReturn(event);

        doThrow(new IllegalStateException(
                "Database unavailable"
        )).when(coordinator).processCapturedPayment(event);

        ResponseEntity<Void> response = controller.receive(
                payload,
                "valid",
                "evt_rzp_004"
        );

        assertEquals(503, response.getStatusCode().value());
    }

    @Test
    void shouldProcessFailedPaymentWebhook() {

        byte[] failedPayload = """
                {
                  "event": "payment.failed"
                }
                """.getBytes(StandardCharsets.UTF_8);

        VerifiedPaymentEvent failedEvent = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                "evt_rzp_failed_001",
                "payment.failed",
                "order_test_789",
                "pay_test_failed_789",
                200000L,
                "INR",
                PaymentStatus.FAILED
        );

        when(parser.parseFailedPayment(
                same(failedPayload),
                eq("valid"),
                eq("evt_rzp_failed_001")
        )).thenReturn(failedEvent);

        ResponseEntity<Void> response = controller.receive(
                failedPayload,
                "valid",
                "evt_rzp_failed_001"
        );

        assertEquals(200, response.getStatusCode().value());

        verify(verifier).verify(
                failedPayload,
                "valid"
        );

        verify(parser).parseFailedPayment(
                failedPayload,
                "valid",
                "evt_rzp_failed_001"
        );

        verify(coordinator).processFailedPayment(failedEvent);

        verify(coordinator, never())
                .processCapturedPayment(any());
    }

    @Test
    void shouldReturn503WhenFailedPaymentProcessingFails() {

        byte[] failedPayload = """
                {
                  "event": "payment.failed"
                }
                """.getBytes(StandardCharsets.UTF_8);

        VerifiedPaymentEvent failedEvent = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                "evt_rzp_failed_002",
                "payment.failed",
                "order_test_999",
                "pay_test_failed_999",
                200000L,
                "INR",
                PaymentStatus.FAILED
        );

        when(parser.parseFailedPayment(
                same(failedPayload),
                eq("valid"),
                eq("evt_rzp_failed_002")
        )).thenReturn(failedEvent);

        doThrow(new IllegalStateException(
                "Database unavailable"
        )).when(coordinator).processFailedPayment(failedEvent);

        ResponseEntity<Void> response = controller.receive(
                failedPayload,
                "valid",
                "evt_rzp_failed_002"
        );

        assertEquals(503, response.getStatusCode().value());

        verify(coordinator).processFailedPayment(failedEvent);
    }

    @Test
    void shouldRejectMissingEventType() {

        byte[] invalidPayload = """
                {
                  "payload": {}
                }
                """.getBytes(StandardCharsets.UTF_8);

        ResponseEntity<Void> response = controller.receive(
                invalidPayload,
                "valid",
                "evt_rzp_invalid_001"
        );

        assertEquals(400, response.getStatusCode().value());

        verify(verifier).verify(invalidPayload, "valid");

        verifyNoInteractions(parser, coordinator);
    }
}
