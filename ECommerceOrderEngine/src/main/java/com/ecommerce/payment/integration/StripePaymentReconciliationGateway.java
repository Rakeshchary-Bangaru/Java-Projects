
package com.ecommerce.payment.integration;

import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Component
public class StripePaymentReconciliationGateway
        implements PaymentReconciliationGateway {

    private final StripeSessionLookup sessionLookup;

    // Used by Spring Boot in the actual application.
    @Autowired
    public StripePaymentReconciliationGateway(
            StripeSessionLookup sessionLookup) {

        this.sessionLookup = Objects.requireNonNull(
                sessionLookup,
                "Stripe session lookup is required"
        );
    }

    // Compatibility constructor for our existing tests.
    public StripePaymentReconciliationGateway(
            String secretKey) {

        this(new StripeSessionLookup(secretKey));
    }

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.STRIPE;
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

        if (providerOrderId == null ||
                providerOrderId.isBlank()) {

            return inconclusive(
                    "Stripe Session ID is unavailable"
            );
        }

        if (!providerOrderId.startsWith("cs_")) {
            return inconclusive(
                    "Invalid Stripe Checkout Session ID"
            );
        }

        try {

            Session session =
                    sessionLookup.retrieve(providerOrderId);

            if (session == null ||
                    !providerOrderId.equals(session.getId())) {

                return inconclusive(
                        "Stripe Session ID mismatch"
                );
            }

            Map<String, String> metadata =
                    session.getMetadata();

            if (metadata == null ||
                    !attemptId.equals(
                            metadata.get("attemptId")
                    ) ||
                    !String.valueOf(orderId).equals(
                            metadata.get("orderId")
                    )) {

                return inconclusive(
                        "Stripe Session metadata mismatch"
                );
            }

            Long stripeAmount = session.getAmountTotal();

            if (stripeAmount == null ||
                    stripeAmount.longValue() != amountMinor) {

                return inconclusive(
                        "Stripe Session amount mismatch"
                );
            }

            String stripeCurrency = session.getCurrency();

            if (stripeCurrency == null ||
                    !currency.toUpperCase(Locale.ROOT)
                            .equals(
                                    stripeCurrency.toUpperCase(
                                            Locale.ROOT
                                    )
                            )) {

                return inconclusive(
                        "Stripe Session currency mismatch"
                );
            }

            if (!"payment".equals(session.getMode())) {

                return inconclusive(
                        "Unexpected Stripe Checkout mode"
                );
            }

            return new ReconciliationResult(
                    ReconciliationOutcome.FOUND,
                    session.getId(),
                    "Matching Stripe Checkout Session verified"
            );

        } catch (StripeException ex) {

            return inconclusive(
                    "Stripe lookup failed: "
                            + ex.getClass().getSimpleName()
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
