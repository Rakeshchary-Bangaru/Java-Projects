
package com.ecommerce.payment.integration.razorpay;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class RazorpayWebhookVerifierTest {

    private static final String SECRET =
            "razorpay_test_webhook_secret";

    private static final String PAYLOAD = """
            {
              "entity": "event",
              "event": "payment.captured",
              "payload": {
                "payment": {
                  "entity": {
                    "id": "pay_test_123",
                    "order_id": "order_test_123",
                    "amount": 200000,
                    "currency": "INR"
                  }
                }
              }
            }
            """;

    private byte[] payloadBytes(String payload) {
        return payload.getBytes(StandardCharsets.UTF_8);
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

    @Test
    void shouldVerifyValidRazorpayWebhook()
            throws Exception {

        RazorpayWebhookVerifier verifier =
                new RazorpayWebhookVerifier(SECRET);

        byte[] payload = payloadBytes(PAYLOAD);

        assertDoesNotThrow(() ->
                verifier.verify(
                        payload,
                        sign(payload)
                )
        );
    }

    @Test
    void shouldRejectTamperedPayload()
            throws Exception {

        RazorpayWebhookVerifier verifier =
                new RazorpayWebhookVerifier(SECRET);

        byte[] original = payloadBytes(PAYLOAD);
        String signature = sign(original);

        byte[] tampered = payloadBytes(
                PAYLOAD.replace(
                        "200000",
                        "900000"
                )
        );

        assertThrows(
                SecurityException.class,
                () -> verifier.verify(
                        tampered,
                        signature
                )
        );
    }

    @Test
    void shouldRejectMissingSignature() {

        RazorpayWebhookVerifier verifier =
                new RazorpayWebhookVerifier(SECRET);

        assertThrows(
                SecurityException.class,
                () -> verifier.verify(
                        payloadBytes(PAYLOAD),
                        null
                )
        );
    }

    @Test
    void shouldRejectIncorrectSignatureFormat() {

        RazorpayWebhookVerifier verifier =
                new RazorpayWebhookVerifier(SECRET);

        assertThrows(
                SecurityException.class,
                () -> verifier.verify(
                        payloadBytes(PAYLOAD),
                        "invalid-signature"
                )
        );
    }

    @Test
    void shouldRejectMissingWebhookSecret() {

        RazorpayWebhookVerifier verifier =
                new RazorpayWebhookVerifier("");

        assertThrows(
                IllegalStateException.class,
                () -> verifier.verify(
                        payloadBytes(PAYLOAD),
                        "invalid-signature"
                )
        );
    }
}
