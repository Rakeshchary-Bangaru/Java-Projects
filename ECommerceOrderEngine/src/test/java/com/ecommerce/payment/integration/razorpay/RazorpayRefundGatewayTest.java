
package com.ecommerce.payment.integration.razorpay;

import com.ecommerce.payment.integration.*;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.net.http.HttpRequest;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import com.ecommerce.payment.integration.RefundCommand;
import org.json.JSONObject;

import static org.junit.jupiter.api.Assertions.*;

class RazorpayRefundGatewayTest {

    private static final String PAYMENT_ID = "pay_test_123";
    private static final String REFUND_ID = "rfnd_test_456";

    private RefundCommand command() {
        return new RefundCommand(
                "local-refund-123",
                PAYMENT_ID,
                "refund-key-12345",
                29900L,
                "INR"
        );
    }

    private String response(String status) {
        return """
                {
                  "id": "rfnd_test_456",
                  "entity": "refund",
                  "payment_id": "pay_test_123",
                  "amount": 29900,
                  "currency": "INR",
                  "status": "%s"
                }
                """.formatted(status);
    }

    @Test
    void shouldSubmitRefundWithIdempotencyHeader() {

        AtomicReference<HttpRequest> captured =
                new AtomicReference<>();

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "rzp_test_key",
                        "test_secret",
                        request -> {
                            captured.set(request);

                            return new RazorpayRefundGateway.HttpResult(
                                    200,
                                    response("pending")
                            );
                        }
                );

        RefundGatewayResult result =
                gateway.submitRefund(command());

        assertEquals(RefundStatus.PENDING, result.status());
        assertEquals(29900L, result.amountMinor());
        assertEquals(REFUND_ID, result.providerRefundId());

        HttpRequest request = captured.get();

        assertEquals("POST", request.method());

        assertTrue(
                request.uri().toString().endsWith(
                        "/payments/pay_test_123/refund"
                )
        );

        assertEquals(
                "refund-key-12345",
                request.headers()
                        .firstValue("X-Refund-Idempotency")
                        .orElseThrow()
        );
    }

    @Test
    void shouldMapProcessedRefundToSucceeded() {

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "key",
                        "secret",
                        request ->
                                new RazorpayRefundGateway.HttpResult(
                                        200,
                                        response("processed")
                                )
                );

        RefundGatewayResult result =
                gateway.submitRefund(command());

        assertEquals(
                RefundStatus.SUCCEEDED,
                result.status()
        );
    }

    @Test
    void shouldRejectMismatchedRefundAmount() {

        String invalid = response("pending")
                .replace(
                        "\"amount\": 29900",
                        "\"amount\": 99900"
                );

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "key",
                        "secret",
                        request ->
                                new RazorpayRefundGateway.HttpResult(
                                        200,
                                        invalid
                                )
                );

        assertThrows(
                IllegalStateException.class,
                () -> gateway.submitRefund(command())
        );
    }

    @Test
    void shouldTreatHttpConflictAsUncertain() {

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "key",
                        "secret",
                        request ->
                                new RazorpayRefundGateway.HttpResult(
                                        409,
                                        "{\"error\":\"conflict\"}"
                                )
                );

        assertThrows(
                IllegalStateException.class,
                () -> gateway.submitRefund(command())
        );
    }

    @Test
    void shouldFetchExistingRefundStatus() {

        AtomicReference<HttpRequest> captured =
                new AtomicReference<>();

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "key",
                        "secret",
                        request -> {
                            captured.set(request);

                            return new RazorpayRefundGateway.HttpResult(
                                    200,
                                    response("processed")
                            );
                        }
                );

        RefundGatewayResult result =
                gateway.getRefundStatus(REFUND_ID);

        assertEquals(
                RefundStatus.SUCCEEDED,
                result.status()
        );

        assertEquals(
                "GET",
                captured.get().method()
        );

        assertTrue(
                captured.get().uri().toString()
                        .endsWith("/refunds/" + REFUND_ID)
        );
    }


    @Test
    void shouldFetchVerifiedRefundSnapshot() {

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "test_key",
                        "test_secret",
                        request ->
                                new RazorpayRefundGateway.HttpResult(
                                        200,
                                        response("processed")
                                )
                );

        VerifiedRefundSnapshot snapshot =
                gateway.getVerifiedRefundStatus(REFUND_ID);

        assertEquals(
                REFUND_ID,
                snapshot.providerRefundId()
        );

        assertEquals(
                PAYMENT_ID,
                snapshot.providerPaymentId()
        );

        assertEquals(
                29900L,
                snapshot.amountMinor()
        );

        assertEquals(
                "INR",
                snapshot.currency()
        );

        assertEquals(
                RefundStatus.SUCCEEDED,
                snapshot.status()
        );
    }

    @Test
    void shouldRejectRefundSnapshotWithWrongRefundId() {

        String incorrectResponse = response("processed")
                .replace(
                        REFUND_ID,
                        "rfnd_wrong_123"
                );

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "test_key",
                        "test_secret",
                        request ->
                                new RazorpayRefundGateway.HttpResult(
                                        200,
                                        incorrectResponse
                                )
                );

        assertThrows(
                IllegalStateException.class,
                () -> gateway.getVerifiedRefundStatus(
                        REFUND_ID
                )
        );
    }

    @Test
    void shouldRejectRefundSnapshotWithoutPaymentId() {

        String incorrectResponse = response("processed")
                .replace(
                        "\"payment_id\": \"pay_test_123\"",
                        "\"payment_id\": \"\""
                );

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "test_key",
                        "test_secret",
                        request ->
                                new RazorpayRefundGateway.HttpResult(
                                        200,
                                        incorrectResponse
                                )
                );

        assertThrows(
                IllegalStateException.class,
                () -> gateway.getVerifiedRefundStatus(
                        REFUND_ID
                )
        );
    }


    @Test
    void shouldFetchRefundsForCapturedPayment() {

        String body = """
            {
              "entity": "collection",
              "count": 2,
              "items": [
                {
                  "id": "rfnd_first",
                  "entity": "refund",
                  "payment_id": "pay_test_123",
                  "amount": 29900,
                  "currency": "INR",
                  "status": "processed"
                },
                {
                  "id": "rfnd_second",
                  "entity": "refund",
                  "payment_id": "pay_test_123",
                  "amount": 50000,
                  "currency": "INR",
                  "status": "pending"
                }
              ]
            }
            """;

        AtomicReference<HttpRequest> captured =
                new AtomicReference<>();

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "test_key",
                        "test_secret",
                        request -> {
                            captured.set(request);

                            return new RazorpayRefundGateway.HttpResult(
                                    200,
                                    body
                            );
                        }
                );

        List<VerifiedRefundSnapshot> refunds =
                gateway.listVerifiedRefundsForPayment(
                        PAYMENT_ID,
                        50,
                        0
                );

        assertEquals(2, refunds.size());

        assertEquals(
                RefundStatus.SUCCEEDED,
                refunds.get(0).status()
        );

        assertEquals(
                RefundStatus.PENDING,
                refunds.get(1).status()
        );

        assertEquals(
                PAYMENT_ID,
                refunds.get(0).providerPaymentId()
        );

        assertEquals("GET", captured.get().method());

        assertTrue(
                captured.get().uri().toString()
                        .contains("/payments/pay_test_123/refunds")
        );

        assertTrue(
                captured.get().uri().toString()
                        .contains("count=50&skip=0")
        );
    }

    @Test
    void shouldRejectCollectionWithDifferentPaymentId() {

        String body = """
            {
              "entity": "collection",
              "count": 1,
              "items": [
                {
                  "id": "rfnd_other",
                  "entity": "refund",
                  "payment_id": "pay_another",
                  "amount": 29900,
                  "currency": "INR",
                  "status": "processed"
                }
              ]
            }
            """;

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "key",
                        "secret",
                        request ->
                                new RazorpayRefundGateway.HttpResult(
                                        200,
                                        body
                                )
                );

        assertThrows(
                IllegalStateException.class,
                () -> gateway.listVerifiedRefundsForPayment(
                        PAYMENT_ID,
                        50,
                        0
                )
        );
    }

    @Test
    void shouldRejectMalformedRefundCollection() {

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "key",
                        "secret",
                        request ->
                                new RazorpayRefundGateway.HttpResult(
                                        200,
                                        """
                                        {
                                          "entity": "collection",
                                          "count": 1
                                        }
                                        """
                                )
                );

        assertThrows(
                IllegalStateException.class,
                () -> gateway.listVerifiedRefundsForPayment(
                        PAYMENT_ID,
                        50,
                        0
                )
        );
    }

    @Test
    void shouldRejectInvalidRefundPagination() {

        RazorpayRefundGateway gateway =
                new RazorpayRefundGateway(
                        "key",
                        "secret",
                        request -> {
                            fail("Invalid pagination must not call Razorpay");

                            return null;
                        }
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> gateway.listVerifiedRefundsForPayment(
                        PAYMENT_ID,
                        0,
                        0
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> gateway.listVerifiedRefundsForPayment(
                        PAYMENT_ID,
                        101,
                        0
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> gateway.listVerifiedRefundsForPayment(
                        PAYMENT_ID,
                        50,
                        -1
                )
        );
    }


    @Test
    void shouldIncludeLocalRefundIdInProviderRequest() throws Exception {

        RefundCommand command = new RefundCommand(
                "refund-local-123",
                "pay_test_123",
                "refund_refundlocal123",
                29900L,
                "INR"
        );

        JSONObject body =
                RazorpayRefundGateway.buildRefundRequestBody(command);

        assertEquals(29900L, body.getLong("amount"));
        assertEquals("normal", body.getString("speed"));

        assertEquals(
                "refund-local-123",
                body.getJSONObject("notes")
                        .getString("ecommerce_refund_id")
        );
    }



    @Test
    void shouldBuildSameRefundPayloadForSameCommand()
            throws Exception {

        RefundCommand command = new RefundCommand(
                "refund-local-123",
                "pay_test_123",
                "refund_refundlocal123",
                29900L,
                "INR"
        );

        JSONObject first =
                RazorpayRefundGateway.buildRefundRequestBody(command);

        JSONObject second =
                RazorpayRefundGateway.buildRefundRequestBody(command);

        assertEquals(
                first.getLong("amount"),
                second.getLong("amount")
        );

        assertEquals(
                first.getString("speed"),
                second.getString("speed")
        );

        assertEquals(
                first.getJSONObject("notes")
                        .getString("ecommerce_refund_id"),
                second.getJSONObject("notes")
                        .getString("ecommerce_refund_id")
        );
    }



    @Test
    void shouldReadLocalRefundIdFromProviderNotes() {

        String body = """
            {
              "entity": "refund",
              "id": "rfnd_test_456",
              "payment_id": "pay_test_123",
              "amount": 29900,
              "currency": "INR",
              "status": "processed",
              "notes": {
                "ecommerce_refund_id": "refund-local-123"
              }
            }
            """;

        var gateway = new RazorpayRefundGateway(
                "test_key",
                "test_secret",
                request -> new RazorpayRefundGateway.HttpResult(
                        200, body
                )
        );

        var result = gateway.getVerifiedRefundStatus(
                "rfnd_test_456"
        );

        assertEquals(
                "refund-local-123",
                result.localRefundId()
        );
    }

    @Test
    void shouldAcceptLegacyRefundWithoutLocalNotes() {

        String body = """
            {
              "entity": "refund",
              "id": "rfnd_test_456",
              "payment_id": "pay_test_123",
              "amount": 29900,
              "currency": "INR",
              "status": "processed",
              "notes": {}
            }
            """;

        var gateway = new RazorpayRefundGateway(
                "test_key",
                "test_secret",
                request -> new RazorpayRefundGateway.HttpResult(
                        200, body
                )
        );

        var result = gateway.getVerifiedRefundStatus(
                "rfnd_test_456"
        );

        assertNull(result.localRefundId());
    }

    @Test
    void shouldRejectMalformedLocalRefundReference() {

        String body = """
            {
              "entity": "refund",
              "id": "rfnd_test_456",
              "payment_id": "pay_test_123",
              "amount": 29900,
              "currency": "INR",
              "status": "processed",
              "notes": {
                "ecommerce_refund_id": 12345
              }
            }
            """;

        var gateway = new RazorpayRefundGateway(
                "test_key",
                "test_secret",
                request -> new RazorpayRefundGateway.HttpResult(
                        200, body
                )
        );

        assertThrows(
                IllegalStateException.class,
                () -> gateway.getVerifiedRefundStatus(
                        "rfnd_test_456"
                )
        );
    }




}
