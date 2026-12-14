
package com.ecommerce.controller;

import com.ecommerce.payment.integration.razorpay.*;
import com.ecommerce.service.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RazorpayRefundSignedWebhookControllerTest {

    private static final String SECRET =
            "test-razorpay-webhook-secret";

    private static final String EVENT_ID =
            "evt_signed_refund_123";

    @Mock
    private RazorpayWebhookEventParser paymentParser;

    @Mock
    private PaymentWebhookCoordinator paymentCoordinator;

    @Mock
    private RazorpayRefundWebhookCoordinator refundCoordinator;

    private RazorpayWebhookController controller;

    @BeforeEach
    void setUp() {

        controller = new RazorpayWebhookController(
                new RazorpayWebhookVerifier(SECRET),
                paymentParser,
                paymentCoordinator,
                JsonMapper.builder().build(),
                new RazorpayRefundWebhookParser(),
                refundCoordinator
        );
    }

    private byte[] refundPayload() {

        String json = """
                {
                  "entity": "event",
                  "event": "refund.processed",
                  "payload": {
                    "refund": {
                      "entity": {
                        "entity": "refund",
                        "id": "rfnd_signed_123",
                        "payment_id": "pay_test_123",
                        "amount": 29900,
                        "currency": "INR",
                        "status": "processed",
                        "notes": {
                          "ecommerce_refund_id": "local-123"
                        }
                      }
                    }
                  }
                }
                """;

        return json.getBytes(StandardCharsets.UTF_8);
    }

    private String sign(byte[] payload) throws Exception {

        Mac mac = Mac.getInstance("HmacSHA256");

        mac.init(
                new SecretKeySpec(
                        SECRET.getBytes(StandardCharsets.UTF_8),
                        "HmacSHA256"
                )
        );

        return HexFormat.of().formatHex(
                mac.doFinal(payload)
        );
    }

    @Test
    void shouldAcceptCorrectlySignedRefundWebhook()
            throws Exception {

        byte[] payload = refundPayload();

        String signature = sign(payload);

        var response = controller.receive(
                payload,
                signature,
                EVENT_ID
        );

        assertEquals(
                200,
                response.getStatusCode().value()
        );

        verify(refundCoordinator, times(1))
                .processRefundOutcome(argThat(event ->
                        EVENT_ID.equals(event.eventId())
                                && "refund.processed".equals(
                                event.eventType()
                        )
                                && "local-123".equals(
                                event.snapshot().localRefundId()
                        )
                ));

        verifyNoInteractions(paymentCoordinator);
    }

    @Test
    void shouldRejectTamperedRefundWebhook()
            throws Exception {

        byte[] original = refundPayload();

        String originalSignature = sign(original);

        byte[] tampered = new String(
                original,
                StandardCharsets.UTF_8
        ).replace(
                "\"amount\": 29900",
                "\"amount\": 39900"
        ).getBytes(StandardCharsets.UTF_8);

        assertFalse(
                java.util.Arrays.equals(original, tampered)
        );

        var response = controller.receive(
                tampered,
                originalSignature,
                EVENT_ID
        );

        assertEquals(
                400,
                response.getStatusCode().value()
        );

        verifyNoInteractions(refundCoordinator);
        verifyNoInteractions(paymentCoordinator);
    }

    @Test
    void shouldReturn503WhenRefundProcessingFails()
            throws Exception {

        byte[] payload = refundPayload();

        doThrow(
                new IllegalStateException(
                        "Simulated database failure"
                )
        ).when(refundCoordinator)
                .processRefundOutcome(any());

        var response = controller.receive(
                payload,
                sign(payload),
                EVENT_ID
        );

        assertEquals(
                503,
                response.getStatusCode().value()
        );

        verify(refundCoordinator, times(1))
                .processRefundOutcome(any());

        verifyNoInteractions(paymentCoordinator);
    }
}
