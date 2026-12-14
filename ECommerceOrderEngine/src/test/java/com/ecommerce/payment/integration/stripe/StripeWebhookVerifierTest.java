
package com.ecommerce.payment.integration.stripe;

import com.stripe.model.Event;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class StripeWebhookVerifierTest {

    private static final String SECRET =
            "whsec_test_secret_123";

    private static final String PAYLOAD = """
            {
              "id": "evt_test_123",
              "object": "event",
              "type": "checkout.session.completed",
              "data": {
                "object": {
                  "id": "cs_test_123",
                  "object": "checkout.session"
                }
              }
            }
            """;

    private String signedHeader(String payload)
            throws Exception {

        long timestamp =
                System.currentTimeMillis() / 1000;

        String signedPayload =
                timestamp + "." + payload;

        Mac mac = Mac.getInstance("HmacSHA256");

        mac.init(new SecretKeySpec(
                SECRET.getBytes(StandardCharsets.UTF_8),
                "HmacSHA256"
        ));

        byte[] signature = mac.doFinal(
                signedPayload.getBytes(
                        StandardCharsets.UTF_8
                )
        );

        StringBuilder hex = new StringBuilder();

        for (byte b : signature) {
            hex.append(
                    String.format("%02x", b & 0xff)
            );
        }

        return "t=" + timestamp + ",v1=" + hex;
    }

    @Test
    void shouldVerifyValidStripeWebhook()
            throws Exception {

        StripeWebhookVerifier verifier =
                new StripeWebhookVerifier(SECRET);

        Event event = verifier.verify(
                PAYLOAD,
                signedHeader(PAYLOAD)
        );

        assertNotNull(event);
        assertEquals(
                "evt_test_123",
                event.getId()
        );
        assertEquals(
                "checkout.session.completed",
                event.getType()
        );
    }

    @Test
    void shouldRejectTamperedPayload()
            throws Exception {

        StripeWebhookVerifier verifier =
                new StripeWebhookVerifier(SECRET);

        String signature = signedHeader(PAYLOAD);

        String tampered = PAYLOAD.replace(
                "cs_test_123",
                "cs_test_999"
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

        StripeWebhookVerifier verifier =
                new StripeWebhookVerifier(SECRET);

        assertThrows(
                SecurityException.class,
                () -> verifier.verify(
                        PAYLOAD,
                        null
                )
        );
    }

    @Test
    void shouldRejectUnconfiguredWebhookSecret() {

        StripeWebhookVerifier verifier =
                new StripeWebhookVerifier("");

        assertThrows(
                IllegalStateException.class,
                () -> verifier.verify(
                        PAYLOAD,
                        "invalid"
                )
        );
    }
}
