
package com.ecommerce.controller;

import com.ecommerce.payment.integration.razorpay.RazorpayWebhookEventParser;
import com.ecommerce.payment.integration.razorpay.RazorpayWebhookVerifier;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundWebhookParser;

import com.ecommerce.service.PaymentWebhookCoordinator;
import com.ecommerce.service.RazorpayRefundWebhookCoordinator;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/webhooks/razorpay")
public class RazorpayWebhookController {

    private final RazorpayWebhookVerifier verifier;
    private final RazorpayWebhookEventParser parser;
    private final PaymentWebhookCoordinator coordinator;
    private final JsonMapper jsonMapper;

    private final RazorpayRefundWebhookParser refundParser;
    private final RazorpayRefundWebhookCoordinator refundCoordinator;

    public RazorpayWebhookController(
            RazorpayWebhookVerifier verifier,
            RazorpayWebhookEventParser parser,
            PaymentWebhookCoordinator coordinator,
            JsonMapper jsonMapper,
            RazorpayRefundWebhookParser refundParser,
            RazorpayRefundWebhookCoordinator refundCoordinator
    ) {
        this.verifier = verifier;
        this.parser = parser;
        this.coordinator = coordinator;
        this.jsonMapper = jsonMapper;
        this.refundParser = refundParser;
        this.refundCoordinator = refundCoordinator;
    }

    @PostMapping
    public ResponseEntity<Void> receive(
            @RequestBody byte[] rawPayload,
            @RequestHeader(
                    value = "X-Razorpay-Signature",
                    required = false
            ) String signature,
            @RequestHeader(
                    value = "X-Razorpay-Event-Id",
                    required = false
            ) String eventId
    ) {

        try {

            /*
             * STEP 1 — Verify the signature against
             * the original raw webhook request body.
             */
            verifier.verify(rawPayload, signature);

            /*
             * STEP 2 — Extract event type only after
             * successful signature verification.
             */
            JsonNode root = jsonMapper.readTree(rawPayload);
            JsonNode type = root.path("event");

            if (!type.isTextual()) {
                throw new IllegalArgumentException(
                        "Missing Razorpay event type"
                );
            }

            String eventType = type.asText();

            /*
             * STEP 3 — Captured payment webhook.
             */
            if ("payment.captured".equals(eventType)) {

                var capturedEvent =
                        parser.parseCapturedPayment(
                                rawPayload,
                                signature,
                                eventId
                        );

                coordinator.processCapturedPayment(
                        capturedEvent
                );

                return ResponseEntity.ok().build();
            }

            /*
             * STEP 4 — Failed payment webhook.
             */
            if ("payment.failed".equals(eventType)) {

                var failedEvent =
                        parser.parseFailedPayment(
                                rawPayload,
                                signature,
                                eventId
                        );

                coordinator.processFailedPayment(
                        failedEvent
                );

                return ResponseEntity.ok().build();
            }

            /*
             * STEP 5 — Razorpay refund outcome webhooks.
             *
             * Both cases have already passed signature
             * verification above.
             */
            if ("refund.processed".equals(eventType)
                    || "refund.failed".equals(eventType)) {

                var refundEvent = refundParser.parse(
                        new String(
                                rawPayload,
                                StandardCharsets.UTF_8
                        ),
                        eventId
                );

                refundCoordinator.processRefundOutcome(
                        refundEvent
                );

                /*
                 * Acknowledge only after processing
                 * succeeds or a duplicate is confirmed.
                 */
                return ResponseEntity.ok().build();
            }

            /*
             * STEP 6 — Other authenticated events.
             *
             * These are currently outside the
             * application's supported event handlers.
             */
            return ResponseEntity.ok().build();

        } catch (SecurityException ex) {

            return ResponseEntity.badRequest().build();

        } catch (IllegalArgumentException ex) {

            return ResponseEntity.badRequest().build();

        } catch (RuntimeException ex) {

            /*
             * Database or temporary processing failures.
             * Allow Razorpay to retry delivery.
             */
            return ResponseEntity.status(503).build();

        } catch (Exception ex) {

            /*
             * Checked parsing errors.
             */
            return ResponseEntity.badRequest().build();
        }
    }
}
