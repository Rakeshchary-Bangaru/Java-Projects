
package com.ecommerce.payment.integration.razorpay;

import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import org.json.JSONObject;
import org.springframework.stereotype.Component;

@Component
public class RazorpayRefundWebhookParser {

    public record ParsedRefundEvent(
            String eventId,
            String eventType,
            VerifiedRefundSnapshot snapshot
    ) {}

    /*
     * IMPORTANT:
     * The caller must verify X-Razorpay-Signature
     * against the original raw body BEFORE calling
     * this parser.
     *
     * Parsing does not establish authenticity.
     */
    public ParsedRefundEvent parse(
            String rawBody,
            String eventId
    ) throws Exception {

        if (rawBody == null || rawBody.isBlank()) {
            throw new IllegalArgumentException(
                    "Webhook payload is required"
            );
        }

        if (eventId == null
                || eventId.isBlank()
                || eventId.length() > 255) {
            throw new IllegalArgumentException(
                    "Valid Razorpay event ID required"
            );
        }

        JSONObject root = new JSONObject(rawBody);

        if (!"event".equals(root.optString("entity", ""))) {
            throw new IllegalStateException(
                    "Invalid Razorpay webhook entity"
            );
        }

        String eventType = root.optString("event", "");

        RefundStatus status = switch (eventType) {
            case "refund.processed" -> RefundStatus.SUCCEEDED;
            case "refund.failed" -> RefundStatus.FAILED;
            default -> throw new IllegalStateException(
                    "Unsupported refund outcome event: " + eventType
            );
        };

        JSONObject payload = root.getJSONObject("payload");
        JSONObject refund = payload
                .getJSONObject("refund")
                .getJSONObject("entity");

        if (!"refund".equals(refund.optString("entity", ""))) {
            throw new IllegalStateException(
                    "Invalid refund payload entity"
            );
        }

        String expectedStatus =
                status == RefundStatus.SUCCEEDED
                        ? "processed"
                        : "failed";

        if (!expectedStatus.equals(
                refund.optString("status", "")
        )) {
            throw new IllegalStateException(
                    "Refund event and payload status mismatch"
            );
        }

        String localRefundId = null;

        JSONObject notes = refund.optJSONObject("notes");

        if (notes != null
                && notes.has("ecommerce_refund_id")) {

            Object reference =
                    notes.opt("ecommerce_refund_id");

            if (!(reference instanceof String value)
                    || value.isBlank()) {
                throw new IllegalStateException(
                        "Invalid local refund reference"
                );
            }

            localRefundId = value;
        }

        VerifiedRefundSnapshot snapshot =
                new VerifiedRefundSnapshot(
                        refund.getString("id"),
                        refund.getString("payment_id"),
                        status,
                        refund.getLong("amount"),
                        refund.getString("currency"),
                        localRefundId
                );

        return new ParsedRefundEvent(
                eventId,
                eventType,
                snapshot
        );
    }
}
