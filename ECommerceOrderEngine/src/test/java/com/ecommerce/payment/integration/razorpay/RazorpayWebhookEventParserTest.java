
package com.ecommerce.payment.integration.razorpay;

import com.ecommerce.payment.integration.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class RazorpayWebhookEventParserTest {

    private static final String SECRET =
            "test_webhook_secret";

    private RazorpayWebhookEventParser parser;

    @BeforeEach
    void setUp() {
        parser = new RazorpayWebhookEventParser(
                new RazorpayWebhookVerifier(SECRET)
        );
    }

    private byte[] payload() {
        return """
                {
                  "event": "payment.captured",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_test_123",
                        "order_id": "order_test_123",
                        "amount": 200000,
                        "currency": "INR",
                        "status": "captured"
                      }
                    }
                  }
                }
                """.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] failedPayload() {
        return """
                {
                  "event": "payment.failed",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_failed_123",
                        "order_id": "order_test_123",
                        "amount": 200000,
                        "currency": "INR",
                        "status": "failed"
                      }
                    }
                  }
                }
                """.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] replace(
            byte[] source,
            String original,
            String replacement
    ) {
        return new String(
                source,
                StandardCharsets.UTF_8
        ).replace(
                original,
                replacement
        ).getBytes(StandardCharsets.UTF_8);
    }

    private String sign(byte[] payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");

        mac.init(new SecretKeySpec(
                SECRET.getBytes(StandardCharsets.UTF_8),
                "HmacSHA256"
        ));

        return HexFormat.of().formatHex(
                mac.doFinal(payload)
        );
    }

    // =====================================================
    // EXISTING CAPTURED-PAYMENT TESTS
    // =====================================================

    @Test
    void shouldParseValidCapturedPayment()
            throws Exception {

        byte[] body = payload();

        VerifiedPaymentEvent event =
                parser.parseCapturedPayment(
                        body,
                        sign(body),
                        "evt_razorpay_001"
                );

        assertEquals(
                PaymentProvider.RAZORPAY,
                event.provider()
        );

        assertEquals(
                "order_test_123",
                event.providerOrderId()
        );

        assertEquals(
                "pay_test_123",
                event.providerPaymentId()
        );

        assertEquals(200000L, event.amountMinor());
        assertEquals("INR", event.currency());

        assertEquals(
                PaymentStatus.CAPTURED,
                event.paymentStatus()
        );
    }

    @Test
    void shouldRejectTamperedPayload() throws Exception {

        byte[] original = payload();
        String signature = sign(original);

        byte[] tampered = replace(
                original,
                "200000",
                "900000"
        );

        assertThrows(
                SecurityException.class,
                () -> parser.parseCapturedPayment(
                        tampered,
                        signature,
                        "evt_razorpay_001"
                )
        );
    }

    @Test
    void shouldRejectMissingEventId() throws Exception {

        byte[] body = payload();

        assertThrows(
                SecurityException.class,
                () -> parser.parseCapturedPayment(
                        body,
                        sign(body),
                        null
                )
        );
    }

    @Test
    void shouldRejectUnsupportedEventType()
            throws Exception {

        byte[] body = replace(
                payload(),
                "payment.captured",
                "payment.failed"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> parser.parseCapturedPayment(
                        body,
                        sign(body),
                        "evt_razorpay_002"
                )
        );
    }

    // =====================================================
    // NEW FAILED-PAYMENT TESTS
    // =====================================================

    @Test
    void shouldParseValidFailedPayment()
            throws Exception {

        byte[] body = failedPayload();

        VerifiedPaymentEvent event =
                parser.parseFailedPayment(
                        body,
                        sign(body),
                        "evt_failed_001"
                );

        assertEquals(
                PaymentProvider.RAZORPAY,
                event.provider()
        );

        assertEquals("evt_failed_001", event.eventId());

        assertEquals(
                "payment.failed",
                event.eventType()
        );

        assertEquals(
                "order_test_123",
                event.providerOrderId()
        );

        assertEquals(
                "pay_failed_123",
                event.providerPaymentId()
        );

        assertEquals(200000L, event.amountMinor());
        assertEquals("INR", event.currency());

        assertEquals(
                PaymentStatus.FAILED,
                event.paymentStatus()
        );
    }

    @Test
    void shouldRejectTamperedFailedPayment()
            throws Exception {

        byte[] original = failedPayload();

        String originalSignature = sign(original);

        byte[] tampered = replace(
                original,
                "200000",
                "900000"
        );

        assertThrows(
                SecurityException.class,
                () -> parser.parseFailedPayment(
                        tampered,
                        originalSignature,
                        "evt_failed_002"
                )
        );
    }

    @Test
    void shouldRejectFailedPaymentWithMissingEventId()
            throws Exception {

        byte[] body = failedPayload();

        assertThrows(
                SecurityException.class,
                () -> parser.parseFailedPayment(
                        body,
                        sign(body),
                        null
                )
        );
    }

    @Test
    void shouldRejectIncorrectFailedPaymentEventType()
            throws Exception {

        byte[] body = replace(
                failedPayload(),
                "payment.failed",
                "payment.authorized"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> parser.parseFailedPayment(
                        body,
                        sign(body),
                        "evt_failed_003"
                )
        );
    }

    @Test
    void shouldRejectPaymentThatIsNotActuallyFailed()
            throws Exception {

        byte[] body = replace(
                failedPayload(),
                "\"status\": \"failed\"",
                "\"status\": \"captured\""
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> parser.parseFailedPayment(
                        body,
                        sign(body),
                        "evt_failed_004"
                )
        );
    }

    @Test
    void shouldRejectFailedPaymentWithMissingPaymentId()
            throws Exception {

        byte[] body = replace(
                failedPayload(),
                "\"id\": \"pay_failed_123\",",
                ""
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> parser.parseFailedPayment(
                        body,
                        sign(body),
                        "evt_failed_005"
                )
        );
    }

    @Test
    void shouldRejectFailedPaymentWithZeroAmount()
            throws Exception {

        byte[] body = replace(
                failedPayload(),
                "\"amount\": 200000",
                "\"amount\": 0"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> parser.parseFailedPayment(
                        body,
                        sign(body),
                        "evt_failed_006"
                )
        );
    }

    @Test
    void shouldRejectMalformedFailedPaymentJson()
            throws Exception {

        byte[] body = """
                {
                  "event": "payment.failed",
                  "payload":
                """.getBytes(StandardCharsets.UTF_8);

        assertThrows(
                IllegalArgumentException.class,
                () -> parser.parseFailedPayment(
                        body,
                        sign(body),
                        "evt_failed_007"
                )
        );
    }
}
