
package com.ecommerce.controller;

import com.ecommerce.payment.integration.stripe.StripeWebhookEventParser;
import com.ecommerce.payment.integration.stripe.StripeWebhookVerifier;
import com.ecommerce.service.PaymentWebhookCoordinator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.stripe.model.Event;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/webhooks/stripe")
public class StripeWebhookController {

    private final StripeWebhookVerifier verifier;
    private final StripeWebhookEventParser parser;
    private final PaymentWebhookCoordinator coordinator;
    private final JsonMapper jsonMapper;

    public StripeWebhookController(
            StripeWebhookVerifier verifier,
            StripeWebhookEventParser parser,
            PaymentWebhookCoordinator coordinator,
            JsonMapper jsonMapper) {
        this.verifier = verifier;
        this.parser = parser;
        this.coordinator = coordinator;
        this.jsonMapper = jsonMapper;
    }

    @PostMapping
    public ResponseEntity<Void> receive(
            @RequestBody byte[] rawPayload,
            @RequestHeader(
                    value = "Stripe-Signature",
                    required = false
            ) String signature) {

        try {
            String payload = new String(
                    rawPayload,
                    StandardCharsets.UTF_8
            );

            // Verify before inspecting any event data.
            Event verified = verifier.verify(
                    payload,
                    signature
            );

            String type = verified.getType();

            if (!"checkout.session.completed".equals(type)
                    && !"checkout.session.async_payment_succeeded"
                    .equals(type)) {

                return ResponseEntity.ok().build();
            }

            // The payload is now signature-verified.
            JsonNode root = jsonMapper.readTree(payload);
            JsonNode status = root.path("data")
                    .path("object")
                    .path("payment_status");

            if (!status.isTextual()) {
                throw new IllegalArgumentException(
                        "Missing Stripe payment status"
                );
            }

            // A completed checkout can still be unpaid.
            // A later async success event can confirm payment.
            if (!"paid".equals(status.asText())) {
                return ResponseEntity.ok().build();
            }

            // Parser verifies again; intentionally defense in depth.
            var paymentEvent = parser.parseCapturedPayment(
                    rawPayload,
                    signature
            );

            coordinator.processCapturedPayment(paymentEvent);

            return ResponseEntity.ok().build();

        } catch (SecurityException ex) {
            return ResponseEntity.badRequest().build();

        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().build();

        } catch (RuntimeException ex) {
            // Processing failed. Allow Stripe to retry.
            return ResponseEntity.status(503).build();
        }
    }
}
