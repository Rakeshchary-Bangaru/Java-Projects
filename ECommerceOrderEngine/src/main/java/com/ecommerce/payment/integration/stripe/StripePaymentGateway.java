
package com.ecommerce.payment.integration.stripe;

import com.ecommerce.payment.integration.*;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.ecommerce.payment.integration.CheckoutConfigurationException;

import java.util.Map;
import java.util.Locale;

@Component
public class StripePaymentGateway implements PaymentGateway {

    private final String secretKey;
    private final String successUrl;
    private final String cancelUrl;

    public StripePaymentGateway(
            @Value("${payment.stripe.secret-key:}") String secretKey,
            @Value("${payment.stripe.success-url:}") String successUrl,
            @Value("${payment.stripe.cancel-url:}") String cancelUrl) {

        this.secretKey = secretKey;
        this.successUrl = successUrl;
        this.cancelUrl = cancelUrl;
    }

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.STRIPE;
    }

    @Override
    public CheckoutSession createCheckout(CheckoutCommand command) {

        validateConfiguration();

        if (command == null
                || command.orderId() <= 0
                || command.amountMinor() <= 0
                || command.currency() == null
                || !command.currency().matches("[A-Za-z]{3}")
                || command.attemptId() == null
                || command.attemptId().isBlank()
                || command.idempotencyKey() == null
                || command.idempotencyKey().isBlank()) {
            throw new IllegalArgumentException(
                    "Invalid Stripe checkout command"
            );
        }

        String currency = command.currency()
                .toLowerCase(Locale.ROOT);

        SessionCreateParams params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setSuccessUrl(successUrl)
                .setCancelUrl(cancelUrl)
                .setClientReferenceId(
                        String.valueOf(command.orderId())
                )
                .putMetadata("orderId",
                        String.valueOf(command.orderId()))
                .putMetadata("attemptId", command.attemptId())
                .addLineItem(
                        SessionCreateParams.LineItem.builder()
                                .setQuantity(1L)
                                .setPriceData(
                                        SessionCreateParams.LineItem.PriceData
                                                .builder()
                                                .setCurrency(currency)
                                                .setUnitAmount(command.amountMinor())
                                                .setProductData(
                                                        SessionCreateParams.LineItem
                                                                .PriceData.ProductData
                                                                .builder()
                                                                .setName(
                                                                        "Order #" + command.orderId()
                                                                )
                                                                .build()
                                                )
                                                .build()
                                )
                                .build()
                )
                .build();

        RequestOptions options = RequestOptions.builder()
                .setApiKey(secretKey)
                .setIdempotencyKey(command.idempotencyKey())
                .build();

        try {
            Session session = Session.create(params, options);

            return new CheckoutSession(
                    PaymentProvider.STRIPE,
                    session.getId(),
                    session.getUrl(),
                    null,
                    Map.of()
            );

        } catch (StripeException e) {
            throw new IllegalStateException(
                    "Stripe checkout creation failed", e
            );
        }
    }

    public CheckoutSession resumeCheckout(
            CheckoutCommand command,
            String sessionId) {

        validateSecretKey();

        if (command == null
                || command.orderId() <= 0
                || command.amountMinor() <= 0
                || command.currency() == null
                || command.attemptId() == null
                || command.attemptId().isBlank()
                || sessionId == null
                || !sessionId.startsWith("cs_")) {

            throw new IllegalArgumentException(
                    "Invalid Stripe checkout resume request"
            );
        }

        try {
            RequestOptions options = RequestOptions.builder()
                    .setApiKey(secretKey)
                    .build();

            Session session = Session.retrieve(sessionId, options);

            if (!sessionId.equals(session.getId())) {
                throw new IllegalStateException(
                        "Stripe Checkout Session ID mismatch"
                );
            }

            Map<String, String> metadata = session.getMetadata();

            if (metadata == null
                    || !command.attemptId().equals(
                    metadata.get("attemptId"))
                    || !String.valueOf(command.orderId()).equals(
                    metadata.get("orderId"))
                    || !String.valueOf(command.orderId()).equals(
                    session.getClientReferenceId())) {

                throw new IllegalStateException(
                        "Stripe Checkout Session identity mismatch"
                );
            }

            if (session.getAmountTotal() == null
                    || session.getAmountTotal().longValue()
                    != command.amountMinor()
                    || session.getCurrency() == null
                    || !session.getCurrency().equalsIgnoreCase(
                    command.currency())) {

                throw new IllegalStateException(
                        "Stripe Checkout amount or currency mismatch"
                );
            }

            if (!"payment".equals(session.getMode())) {
                throw new IllegalStateException(
                        "Unexpected Stripe Checkout mode"
                );
            }

            if ("paid".equals(session.getPaymentStatus())) {
                throw new IllegalStateException(
                        "Stripe payment is already paid. "
                                + "Wait for webhook confirmation or reconciliation."
                );
            }

            if (!"open".equals(session.getStatus())
                    || session.getUrl() == null
                    || session.getUrl().isBlank()) {

                throw new IllegalStateException(
                        "Stripe Checkout Session is no longer open"
                );
            }

            return new CheckoutSession(
                    PaymentProvider.STRIPE,
                    session.getId(),
                    session.getUrl(),
                    null,
                    Map.of()
            );

        } catch (StripeException ex) {
            throw new IllegalStateException(
                    "Stripe Checkout Session lookup failed",
                    ex
            );
        }
    }

    @Override
    public ProviderPaymentStatus getPaymentStatus(
            String providerPaymentId) {

        validateSecretKey();

        if (providerPaymentId == null
                || providerPaymentId.isBlank()) {
            throw new IllegalArgumentException(
                    "Stripe session ID is required"
            );
        }

        try {
            RequestOptions options = RequestOptions.builder()
                    .setApiKey(secretKey)
                    .build();

            // This identifier is a Stripe Checkout Session ID.
            Session session = Session.retrieve(
                    providerPaymentId,
                    options
            );

            PaymentStatus status = mapStatus(session);

            return new ProviderPaymentStatus(
                    session.getId(),
                    status,
                    session.getAmountTotal() == null
                            ? 0L
                            : session.getAmountTotal(),
                    session.getCurrency()
            );

        } catch (StripeException e) {
            throw new IllegalStateException(
                    "Stripe payment status lookup failed", e
            );
        }
    }

    private PaymentStatus mapStatus(Session session) {

        if ("paid".equals(session.getPaymentStatus())) {
            return PaymentStatus.CAPTURED;
        }

        if ("expired".equals(session.getStatus())) {
            return PaymentStatus.CANCELLED;
        }

        return PaymentStatus.PENDING;
    }

    private void validateSecretKey() {
        if (secretKey == null || secretKey.isBlank()) {
            throw new CheckoutConfigurationException(
                    "Stripe secret key is not configured"
            );
        }
    }

    private void validateConfiguration() {
        validateSecretKey();

        if (successUrl == null || successUrl.isBlank()
                || cancelUrl == null || cancelUrl.isBlank()) {
            throw new CheckoutConfigurationException(
                    "Stripe redirect URLs are not configured"
            );
        }
    }
}
