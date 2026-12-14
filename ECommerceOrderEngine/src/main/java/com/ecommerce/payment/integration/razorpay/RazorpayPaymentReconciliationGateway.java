
package com.ecommerce.payment.integration.razorpay;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentReconciliationGateway;
import com.ecommerce.payment.integration.ReconciliationOutcome;
import com.ecommerce.payment.integration.ReconciliationResult;

import com.razorpay.Order;
import com.razorpay.RazorpayException;

import org.json.JSONObject;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Objects;

@Component
public class RazorpayPaymentReconciliationGateway
        implements PaymentReconciliationGateway {

    private final RazorpayOrderLookup orderLookup;

    public RazorpayPaymentReconciliationGateway(
            RazorpayOrderLookup orderLookup) {

        this.orderLookup = Objects.requireNonNull(
                orderLookup,
                "Razorpay order lookup is required"
        );
    }

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.RAZORPAY;
    }

    @Override
    public ReconciliationResult reconcile(
            String attemptId,
            String providerOrderId,
            long orderId,
            long amountMinor,
            String currency) {

        if (attemptId == null || attemptId.isBlank()
                || orderId <= 0
                || amountMinor <= 0
                || currency == null
                || !currency.matches("[A-Za-z]{3}")) {

            throw new IllegalArgumentException(
                    "Valid reconciliation details are required"
            );
        }

        if (providerOrderId == null
                || providerOrderId.isBlank()) {
            return inconclusive(
                    "Razorpay Order ID is unavailable"
            );
        }

        if (!providerOrderId.startsWith("order_")) {
            return inconclusive(
                    "Invalid Razorpay Order ID"
            );
        }

        try {
            Order providerOrder =
                    orderLookup.retrieve(providerOrderId);

            if (providerOrder == null) {
                return inconclusive(
                        "Razorpay returned no order"
                );
            }

            JSONObject data = providerOrder.toJson();

            if (data == null) {
                return inconclusive(
                        "Razorpay order data is missing"
                );
            }

            if (!providerOrderId.equals(
                    data.optString("id", ""))) {
                return inconclusive(
                        "Razorpay Order ID mismatch"
                );
            }

            if (!data.has("amount")
                    || !(data.opt("amount") instanceof Number)
                    || data.getLong("amount") != amountMinor) {
                return inconclusive(
                        "Razorpay order amount mismatch"
                );
            }

            if (!currency.toUpperCase(Locale.ROOT).equals(
                    data.optString("currency", "")
                            .toUpperCase(Locale.ROOT))) {
                return inconclusive(
                        "Razorpay order currency mismatch"
                );
            }

            // New orders will use pa-<attempt UUID>.
            String expectedReceipt = "pa-" + attemptId;

            if (!expectedReceipt.equals(
                    data.optString("receipt", ""))) {
                return inconclusive(
                        "Razorpay receipt mismatch"
                );
            }

            JSONObject notes = data.optJSONObject("notes");

            if (notes == null
                    || !attemptId.equals(
                    notes.optString("attemptId", ""))
                    || !String.valueOf(orderId).equals(
                    notes.optString("orderId", ""))) {
                return inconclusive(
                        "Razorpay order notes mismatch"
                );
            }

            return new ReconciliationResult(
                    ReconciliationOutcome.FOUND,
                    providerOrderId,
                    "Matching Razorpay order verified"
            );

        } catch (RazorpayException | RuntimeException ex) {
            return inconclusive(
                    "Razorpay lookup or verification failed"
            );
        }
    }

    private ReconciliationResult inconclusive(
            String message) {

        return new ReconciliationResult(
                ReconciliationOutcome.INCONCLUSIVE,
                null,
                message
        );
    }
}
