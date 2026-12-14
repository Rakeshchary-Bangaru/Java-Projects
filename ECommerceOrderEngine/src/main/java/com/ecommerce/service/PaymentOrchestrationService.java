
package com.ecommerce.service;

import com.ecommerce.payment.integration.CheckoutCommand;
import com.ecommerce.payment.integration.CheckoutConfigurationException;
import com.ecommerce.payment.integration.CheckoutSession;
import com.ecommerce.payment.integration.PaymentGateway;
import com.ecommerce.payment.integration.PaymentGatewayRegistry;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.ProviderPaymentStatus;
import com.ecommerce.payment.integration.razorpay.RazorpayPaymentGateway;
import com.ecommerce.payment.integration.stripe.StripePaymentGateway;

import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class PaymentOrchestrationService {

    private final PaymentAttemptService paymentAttemptService;
    private final CheckoutCreationClaimService claimService;
    private final PaymentGatewayRegistry gatewayRegistry;
    private final CheckoutResultPersistenceService persistenceService;
    private final CheckoutRecoveryService recoveryService;

    public PaymentOrchestrationService(
            PaymentAttemptService paymentAttemptService,
            CheckoutCreationClaimService claimService,
            PaymentGatewayRegistry gatewayRegistry,
            CheckoutResultPersistenceService persistenceService,
            CheckoutRecoveryService recoveryService
    ) {
        this.paymentAttemptService = paymentAttemptService;
        this.claimService = claimService;
        this.gatewayRegistry = gatewayRegistry;
        this.persistenceService = persistenceService;
        this.recoveryService = recoveryService;
    }

    /**
     * Initiates checkout for an authenticated customer.
     *
     * The authenticatedUserId must come from the validated
     * Spring Security identity, never from the request body.
     *
     * Do not annotate this method with @Transactional.
     * External provider requests must not hold database locks.
     */
    public CheckoutSession initiatePayment(
            long orderId,
            long authenticatedUserId,
            PaymentProvider provider
    ) {

        if (orderId <= 0 || authenticatedUserId <= 0) {
            throw new IllegalArgumentException(
                    "Valid order and user IDs are required"
            );
        }

        Objects.requireNonNull(
                provider,
                "Payment provider is required"
        );

        /*
         * STEP 1: PREPARE PAYMENT
         *
         * prepareAttempt():
         * - Locks the order.
         * - Validates customer ownership.
         * - Rejects terminal order statuses.
         * - Reuses the active attempt for the same provider.
         * - Prevents switching providers during an active attempt.
         */
        var attempt = paymentAttemptService.prepareAttempt(
                orderId,
                authenticatedUserId,
                provider
        );

        CheckoutCommand command = new CheckoutCommand(
                attempt.attemptId(),
                attempt.orderId(),
                attempt.amountMinor(),
                attempt.currency(),
                attempt.idempotencyKey()
        );

        /*
         * STEP 2: RESUME EXISTING RAZORPAY CHECKOUT
         *
         * A previously created Razorpay order can be reused
         * when the application payment attempt is PENDING.
         *
         * Do not create another provider order.
         */
        if (provider == PaymentProvider.RAZORPAY
                && attempt.status() == PaymentStatus.PENDING
                && attempt.providerOrderId() != null
                && !attempt.providerOrderId().isBlank()) {

            PaymentGateway gateway =
                    gatewayRegistry.getGateway(provider);

            if (!(gateway instanceof RazorpayPaymentGateway razorpay)) {
                throw new IllegalStateException(
                        "Razorpay gateway configuration mismatch"
                );
            }

            /*
             * Verify provider-side order state before resuming.
             */
            ProviderPaymentStatus providerStatus =
                    gateway.getPaymentStatus(
                            attempt.providerOrderId()
                    );

            if (providerStatus == null) {
                throw new IllegalStateException(
                        "Razorpay returned no payment status"
                );
            }

            if (!Objects.equals(
                    providerStatus.providerPaymentId(),
                    attempt.providerOrderId())) {

                throw new IllegalStateException(
                        "Razorpay provider order identity mismatch"
                );
            }

            if (providerStatus.amountMinor()
                    != attempt.amountMinor()
                    || providerStatus.currency() == null
                    || !attempt.currency().equalsIgnoreCase(
                    providerStatus.currency())) {

                throw new IllegalStateException(
                        "Razorpay checkout amount or currency mismatch"
                );
            }

            if (providerStatus.status() == PaymentStatus.CAPTURED) {
                throw new IllegalStateException(
                        "Payment already captured by Razorpay. "
                                + "Wait for webhook confirmation "
                                + "or reconcile the order."
                );
            }

            if (providerStatus.status() != PaymentStatus.CREATED
                    && providerStatus.status() != PaymentStatus.PENDING) {

                throw new IllegalStateException(
                        "Razorpay order is not eligible for retry"
                );
            }

            /*
             * Recheck application state after the provider lookup.
             *
             * prepareAttempt() locks the order and checks
             * ownership and terminal statuses again.
             */
            var currentAttempt =
                    paymentAttemptService.prepareAttempt(
                            orderId,
                            authenticatedUserId,
                            provider
                    );

            if (!Objects.equals(
                    currentAttempt.attemptId(),
                    attempt.attemptId())
                    || currentAttempt.status() != PaymentStatus.PENDING
                    || !Objects.equals(
                    currentAttempt.providerOrderId(),
                    attempt.providerOrderId())) {

                throw new IllegalStateException(
                        "Payment state changed during checkout retry"
                );
            }

            return razorpay.resumeCheckout(
                    command,
                    currentAttempt.providerOrderId()
            );
        }

        /*
         * RESUME EXISTING STRIPE CHECKOUT
         *
         * Retrieve and validate the provider session before
         * returning its existing hosted checkout URL.
         */
        if (provider == PaymentProvider.STRIPE
                && attempt.status() == PaymentStatus.PENDING
                && attempt.providerOrderId() != null
                && !attempt.providerOrderId().isBlank()) {

            PaymentGateway gateway =
                    gatewayRegistry.getGateway(provider);

            if (!(gateway instanceof StripePaymentGateway stripe)) {
                throw new IllegalStateException(
                        "Stripe gateway configuration mismatch"
                );
            }

            CheckoutSession resumedSession =
                    stripe.resumeCheckout(
                            command,
                            attempt.providerOrderId()
                    );

            /*
             * Revalidate internal state after the external
             * Stripe API lookup.
             */
            var currentAttempt =
                    paymentAttemptService.prepareAttempt(
                            orderId,
                            authenticatedUserId,
                            provider
                    );

            if (!Objects.equals(
                    currentAttempt.attemptId(),
                    attempt.attemptId())
                    || currentAttempt.status() != PaymentStatus.PENDING
                    || !Objects.equals(
                    currentAttempt.providerOrderId(),
                    resumedSession.providerOrderId())) {

                throw new IllegalStateException(
                        "Payment state changed during Stripe checkout resume"
                );
            }

            return resumedSession;
        }

        /*
         * STEP 3: CLAIM NEW CHECKOUT CREATION
         *
         * Existing UNKNOWN or IN_PROGRESS attempts cannot
         * be claimed again without reconciliation.
         */
        boolean claimed = claimService.claim(
                attempt.attemptId()
        );

        if (!claimed) {
            throw new IllegalStateException(
                    "Checkout creation is already claimed "
                            + "or requires reconciliation"
            );
        }

        /*
         * STEP 4: CREATE PROVIDER CHECKOUT
         *
         * Keep gateway lookup inside try so an unexpected
         * lookup failure does not leave the attempt
         * permanently IN_PROGRESS.
         */
        try {

            PaymentGateway gateway =
                    gatewayRegistry.getGateway(provider);

            CheckoutSession session =
                    gateway.createCheckout(command);

            persistenceService.saveCheckoutResult(
                    attempt.attemptId(),
                    session
            );

            return session;

        } catch (CheckoutConfigurationException ex) {

            /*
             * Definite pre-provider configuration failure.
             *
             * Only use this exception when no external
             * payment-provider request was made.
             */
            try {
                recoveryService.markDefiniteFailure(
                        attempt.attemptId()
                );

            } catch (RuntimeException recoveryException) {
                ex.addSuppressed(recoveryException);
            }

            throw ex;

        } catch (RuntimeException ex) {

            /*
             * The provider may have received the request.
             *
             * Preserve UNKNOWN rather than incorrectly
             * marking an uncertain attempt FAILED.
             */
            try {
                recoveryService.markUnknown(
                        attempt.attemptId()
                );

            } catch (RuntimeException recoveryException) {
                ex.addSuppressed(recoveryException);
            }

            throw ex;
        }
    }
}
