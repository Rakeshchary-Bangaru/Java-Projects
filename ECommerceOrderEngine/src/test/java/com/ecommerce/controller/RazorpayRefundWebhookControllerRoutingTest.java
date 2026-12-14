
package com.ecommerce.controller;

import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayWebhookVerifier;
import com.ecommerce.payment.integration.razorpay.RazorpayWebhookEventParser;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundWebhookParser;
import com.ecommerce.service.PaymentWebhookCoordinator;
import com.ecommerce.service.RazorpayRefundWebhookCoordinator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.ecommerce.payment.integration.razorpay.RazorpayRefundWebhookParser;
import com.ecommerce.service.RazorpayRefundWebhookCoordinator;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RazorpayRefundWebhookControllerRoutingTest {

    private static final String EVENT_ID = "evt_refund_123";

    @Mock
    private RazorpayWebhookVerifier verifier;

    @Mock
    private RazorpayWebhookEventParser paymentParser;

    @Mock
    private PaymentWebhookCoordinator paymentCoordinator;

    @Mock
    private JsonMapper jsonMapper;

    @Mock
    private RazorpayRefundWebhookParser refundParser;

    @Mock
    private RazorpayRefundWebhookCoordinator refundCoordinator;





    @Test
    void shouldRouteVerifiedRefundProcessedWebhook()
            throws Exception {

        byte[] payload =
                "test-payload".getBytes(StandardCharsets.UTF_8);

        JsonNode root = mock(JsonNode.class);
        JsonNode eventType = mock(JsonNode.class);

        when(jsonMapper.readTree(payload)).thenReturn(root);
        when(root.path("event")).thenReturn(eventType);
        when(eventType.isTextual()).thenReturn(true);
        when(eventType.asText()).thenReturn("refund.processed");

        var snapshot = new VerifiedRefundSnapshot(
                "rfnd_456",
                "pay_test_123",
                RefundStatus.SUCCEEDED,
                29900L,
                "INR",
                "local-123"
        );

        var parsed =
                new RazorpayRefundWebhookParser.ParsedRefundEvent(
                        EVENT_ID,
                        "refund.processed",
                        snapshot
                );

        when(refundParser.parse(
                "test-payload",
                EVENT_ID
        )).thenReturn(parsed);

        var controller = new RazorpayWebhookController(
                verifier,
                paymentParser,
                paymentCoordinator,
                jsonMapper,
                refundParser,
                refundCoordinator
        );

        var response = controller.receive(
                payload,
                "valid-signature",
                EVENT_ID
        );

        assertEquals(200, response.getStatusCode().value());

        var order = inOrder(
                verifier,
                refundParser,
                refundCoordinator
        );

        order.verify(verifier)
                .verify(payload, "valid-signature");

        order.verify(refundParser)
                .parse("test-payload", EVENT_ID);

        order.verify(refundCoordinator)
                .processRefundOutcome(parsed);

        verifyNoInteractions(paymentCoordinator);
    }

    @Test
    void shouldRejectInvalidSignatureBeforeRefundParsing() {

        byte[] payload =
                "test-payload".getBytes(StandardCharsets.UTF_8);

        doThrow(new SecurityException(
                "Invalid webhook signature"
        )).when(verifier).verify(
                payload,
                "invalid-signature"
        );

        var controller = new RazorpayWebhookController(
                verifier,
                paymentParser,
                paymentCoordinator,
                jsonMapper,
                refundParser,
                refundCoordinator
        );

        var response = controller.receive(
                payload,
                "invalid-signature",
                EVENT_ID
        );

        assertEquals(400, response.getStatusCode().value());

        verifyNoInteractions(refundParser);
        verifyNoInteractions(refundCoordinator);
        verifyNoInteractions(paymentCoordinator);
        verifyNoInteractions(jsonMapper);
    }
}
