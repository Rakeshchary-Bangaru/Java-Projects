
package com.ecommerce.payment.integration.razorpay;

import com.ecommerce.payment.integration.*;

import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import org.json.JSONArray;
import java.util.ArrayList;
import java.util.List;

@Component
public class RazorpayRefundGateway implements RefundGateway {

    private static final String API_BASE =
            "https://api.razorpay.com/v1";

    private final String keyId;
    private final String keySecret;
    private final Transport transport;

    /*
     * Real application constructor.
     */
    @Autowired
    public RazorpayRefundGateway(
            @Value("${payment.razorpay.key-id:}") String keyId,
            @Value("${payment.razorpay.key-secret:}") String keySecret
    ) {
        this(
                keyId,
                keySecret,
                request -> {
                    HttpClient client = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(10))
                            .build();

                    HttpResponse<String> response =
                            client.send(
                                    request,
                                    HttpResponse.BodyHandlers.ofString()
                            );

                    return new HttpResult(
                            response.statusCode(),
                            response.body()
                    );
                }
        );
    }

    /*
     * Package-private constructor for unit tests.
     * Tests never contact Razorpay.
     */
    RazorpayRefundGateway(
            String keyId,
            String keySecret,
            Transport transport
    ) {
        this.keyId = keyId;
        this.keySecret = keySecret;
        this.transport = transport;
    }

    @FunctionalInterface
    interface Transport {
        HttpResult send(HttpRequest request)
                throws IOException, InterruptedException;
    }

    record HttpResult(int statusCode, String body) {}

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.RAZORPAY;
    }

    /*
     * =====================================================
     * CREATE REFUND
     * =====================================================
     *
     * Must be invoked only after a committed
     * SUBMITTING database claim.
     */
    @Override
    public RefundGatewayResult submitRefund(
            RefundCommand command
    ) {
        validateConfiguration();

        if (command == null) {
            throw new IllegalArgumentException(
                    "Refund command is required"
            );
        }

        JSONObject body = buildRefundRequestBody(command);


        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(
                        API_BASE
                                + "/payments/"
                                + command.providerPaymentId()
                                + "/refund"
                ))
                .timeout(Duration.ofSeconds(30))
                .header(
                        "Authorization",
                        authorizationHeader()
                )
                .header(
                        "Content-Type",
                        "application/json"
                )
                .header(
                        "X-Refund-Idempotency",
                        command.idempotencyKey()
                )
                .POST(
                        HttpRequest.BodyPublishers.ofString(
                                body.toString()
                        )
                )
                .build();

        JSONObject response = execute(request);

        RefundGatewayResult result = parseResult(response);

        /*
         * The result must match the original request.
         * A mismatched result is unsafe to trust.
         */
        if (result.amountMinor() != command.amountMinor()) {
            throw new IllegalStateException(
                    "Razorpay refund amount mismatch"
            );
        }

        if (!result.currency().equals(command.currency())) {
            throw new IllegalStateException(
                    "Razorpay refund currency mismatch"
            );
        }

        String paymentId = response.optString(
                "payment_id",
                ""
        );

        if (!command.providerPaymentId().equals(paymentId)) {
            throw new IllegalStateException(
                    "Razorpay refund payment ID mismatch"
            );
        }

        return result;
    }

    /*
     * =====================================================
     * FETCH REFUND
     * =====================================================
     *
     * Used by reconciliation after a provider
     * refund ID has been saved.
     */
    @Override
    public RefundGatewayResult getRefundStatus(
            String providerRefundId
    ) {
        validateConfiguration();

        if (
                providerRefundId == null
                        || !providerRefundId.matches("rfnd_[A-Za-z0-9_-]+")
        ) {
            throw new IllegalArgumentException(
                    "Valid Razorpay refund ID is required"
            );
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(
                        API_BASE
                                + "/refunds/"
                                + providerRefundId
                ))
                .timeout(Duration.ofSeconds(30))
                .header(
                        "Authorization",
                        authorizationHeader()
                )
                .GET()
                .build();

        RefundGatewayResult result = parseResult(
                execute(request)
        );

        if (!providerRefundId.equals(result.providerRefundId())) {
            throw new IllegalStateException(
                    "Razorpay returned a different refund ID"
            );
        }

        return result;
    }


    /*
     * Build the Razorpay refund payload.
     *
     * The local refund ID is included in Razorpay notes
     * to support future crash-recovery correlation.
     *
     * A previously submitted refund must retain its
     * original request payload for any future retry.
     */
    static JSONObject buildRefundRequestBody(
            RefundCommand command
    ) {
        if (command == null) {
            throw new IllegalArgumentException(
                    "Refund command is required"
            );
        }

        JSONObject notes = new JSONObject()
                .put(
                        "ecommerce_refund_id",
                        command.refundId()
                );

        return new JSONObject()
                .put("amount", command.amountMinor())
                .put("speed", "normal")
                .put("notes", notes);
    }


    /*
     * =====================================================
     * HTTP EXECUTION
     * =====================================================
     */
    private JSONObject execute(HttpRequest request) {

        try {
            HttpResult response = transport.send(request);

            /*
             * All unsuccessful HTTP responses remain
             * uncertain at this adapter boundary.
             *
             * The coordinator will not release funds
             * merely because an HTTP request failed.
             */
            if (
                    response.statusCode() < 200
                            || response.statusCode() >= 300
            ) {
                throw new IllegalStateException(
                        "Razorpay refund request returned HTTP "
                                + response.statusCode()
                );
            }

            return new JSONObject(response.body());

        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Razorpay refund request interrupted",
                    ex
            );

        } catch (IOException ex) {
            throw new IllegalStateException(
                    "Razorpay refund transport failure",
                    ex
            );
        }
    }

    /*
     * =====================================================
     * RESPONSE VALIDATION
     * =====================================================
     */
    private RefundGatewayResult parseResult(JSONObject response) {

        if (!"refund".equals(
                response.optString("entity", "")
        )) {
            throw new IllegalStateException(
                    "Invalid Razorpay refund entity"
            );
        }

        String refundId = response.optString("id", "");

        if (!refundId.matches("rfnd_[A-Za-z0-9_-]+")) {
            throw new IllegalStateException(
                    "Invalid provider refund ID"
            );
        }

        String rawStatus = response.optString(
                "status",
                ""
        );

        RefundStatus status = switch (rawStatus) {
            case "pending" -> RefundStatus.PENDING;
            case "processed" -> RefundStatus.SUCCEEDED;
            case "failed" -> RefundStatus.FAILED;

            default -> throw new IllegalStateException(
                    "Unsupported Razorpay refund status"
            );
        };

        long amount = response.getLong("amount");

        String currency = response.optString(
                "currency",
                ""
        );

        return new RefundGatewayResult(
                refundId,
                status,
                amount,
                currency
        );
    }

    /*
     * =====================================================
     * AUTHENTICATION
     * =====================================================
     */
    private String authorizationHeader() {

        String credentials =
                keyId + ":" + keySecret;

        String encoded = Base64.getEncoder()
                .encodeToString(
                        credentials.getBytes(
                                StandardCharsets.UTF_8
                        )
                );

        return "Basic " + encoded;
    }

    private void validateConfiguration() {
        if (
                keyId == null
                        || keyId.isBlank()
                        || keySecret == null
                        || keySecret.isBlank()
        ) {
            throw new IllegalStateException(
                    "Razorpay credentials are not configured"
            );
        }
    }


    /*
     * Fetch a refund together with its original
     * Razorpay payment ID.
     *
     * This method performs a provider lookup only.
     * It does not update database state.
     */
    public VerifiedRefundSnapshot getVerifiedRefundStatus(
            String providerRefundId
    ) {

        validateConfiguration();

        if (providerRefundId == null
                || !providerRefundId.matches(
                "rfnd_[A-Za-z0-9_-]+")) {

            throw new IllegalArgumentException(
                    "Valid Razorpay refund ID is required"
            );
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(
                        API_BASE + "/refunds/" + providerRefundId
                ))
                .timeout(Duration.ofSeconds(30))
                .header(
                        "Authorization",
                        authorizationHeader()
                )
                .GET()
                .build();

        JSONObject response = execute(request);

        RefundGatewayResult result = parseResult(response);

        if (!providerRefundId.equals(
                result.providerRefundId())) {

            throw new IllegalStateException(
                    "Razorpay returned a different refund ID"
            );
        }

        String providerPaymentId =
                response.optString("payment_id", "");

        if (!providerPaymentId.matches(
                "pay_[A-Za-z0-9_-]+")) {

            throw new IllegalStateException(
                    "Razorpay refund response has invalid payment ID"
            );
        }

        return new VerifiedRefundSnapshot(
                result.providerRefundId(),
                providerPaymentId,
                result.status(),
                result.amountMinor(),
                result.currency(),
                extractLocalRefundId(response)
        );
    }


    private String extractLocalRefundId(JSONObject response) {

        if (!response.has("notes")
                || response.isNull("notes")) {
            return null;
        }

        JSONObject notes = response.optJSONObject("notes");

        if (notes == null) {
            throw new IllegalStateException(
                    "Invalid Razorpay refund notes"
            );
        }

        if (!notes.has("ecommerce_refund_id")) {
            return null;
        }

        Object value = notes.opt("ecommerce_refund_id");

        if (!(value instanceof String localId)
                || localId.isBlank()
                || localId.length() > 255) {
            throw new IllegalStateException(
                    "Invalid local refund ID in Razorpay notes"
            );
        }

        return localId;
    }



    /*
     * Read-only lookup of refunds associated with a
     * captured Razorpay payment.
     *
     * This method does NOT:
     * - create or retry a refund
     * - change local database state
     * - match refunds to local requests by amount
     *
     * Pagination is explicit to avoid assuming the
     * first page contains every refund.
     */
    public List<VerifiedRefundSnapshot> listVerifiedRefundsForPayment(
            String providerPaymentId,
            int count,
            int skip
    ) {

        validateConfiguration();

        if (providerPaymentId == null
                || !providerPaymentId.matches(
                "pay_[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "Valid Razorpay payment ID is required"
            );
        }

        if (count < 1 || count > 100) {
            throw new IllegalArgumentException(
                    "Refund page size must be between 1 and 100"
            );
        }

        if (skip < 0) {
            throw new IllegalArgumentException(
                    "Refund pagination offset cannot be negative"
            );
        }

        String endpoint = API_BASE
                + "/payments/"
                + providerPaymentId
                + "/refunds?count="
                + count
                + "&skip="
                + skip;

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofSeconds(30))
                .header(
                        "Authorization",
                        authorizationHeader()
                )
                .GET()
                .build();

        JSONObject response = execute(request);

        if (!"collection".equals(
                response.optString("entity", "")
        )) {
            throw new IllegalStateException(
                    "Invalid Razorpay refund collection"
            );
        }

        JSONArray items = response.optJSONArray("items");

        if (items == null) {
            throw new IllegalStateException(
                    "Razorpay refund collection has no items array"
            );
        }

        List<VerifiedRefundSnapshot> snapshots =
                new ArrayList<>();

        for (int i = 0; i < items.length(); i++) {

            JSONObject item = items.getJSONObject(i);

            RefundGatewayResult parsed = parseResult(item);

            String paymentId = item.optString(
                    "payment_id",
                    ""
            );

            /*
             * Reject the whole response if any item
             * refers to a different payment.
             */
            if (!providerPaymentId.equals(paymentId)) {
                throw new IllegalStateException(
                        "Refund collection contains a different payment ID"
                );
            }

            snapshots.add(
                    new VerifiedRefundSnapshot(
                            parsed.providerRefundId(),
                            paymentId,
                            parsed.status(),
                            parsed.amountMinor(),
                            parsed.currency(),
                            extractLocalRefundId(item)
                    )
            );
        }

        return List.copyOf(snapshots);
    }


}
