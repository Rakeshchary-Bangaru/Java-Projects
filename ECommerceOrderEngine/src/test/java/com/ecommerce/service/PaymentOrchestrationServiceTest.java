
package com.ecommerce.service;

import com.ecommerce.payment.integration.CheckoutCommand;
import com.ecommerce.payment.integration.CheckoutSession;
import com.ecommerce.payment.integration.PaymentGateway;
import com.ecommerce.payment.integration.PaymentGatewayRegistry;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;

import com.ecommerce.payment.integration.ProviderPaymentStatus;
import com.ecommerce.payment.integration.razorpay.RazorpayPaymentGateway;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentOrchestrationServiceTest {

    private static final long ORDER_ID = 1001L;
    private static final long USER_ID = 42L;
    private static final long AMOUNT = 200000L;
    private static final String ATTEMPT_ID = "ATT-001";
    private static final String IDEMPOTENCY_KEY = "checkout-ATT-001";

    @Mock
    private PaymentAttemptService attemptService;

    @Mock
    private CheckoutCreationClaimService claimService;

    @Mock
    private PaymentGatewayRegistry gatewayRegistry;

    @Mock
    private CheckoutResultPersistenceService persistenceService;

    @Mock
    private CheckoutRecoveryService recoveryService;

    @Mock
    private PaymentGateway gateway;

    @Mock
    private RazorpayPaymentGateway razorpayGateway;

    @InjectMocks
    private PaymentOrchestrationService orchestrationService;

    private PaymentAttemptService.PaymentAttemptResult preparedAttempt() {
        return new PaymentAttemptService.PaymentAttemptResult(
                ATTEMPT_ID,
                ORDER_ID,
                PaymentProvider.STRIPE,
                IDEMPOTENCY_KEY,
                null,
                AMOUNT,
                "INR",
                PaymentStatus.CREATED,
                true
        );
    }

    private CheckoutSession stripeSession() {
        return new CheckoutSession(
                PaymentProvider.STRIPE,
                "cs_test_123",
                "https://checkout.stripe.com/test",
                null,
                Map.of()
        );
    }

    private void stubPreparedAttempt() {
        when(attemptService.prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.STRIPE
        )).thenReturn(preparedAttempt());
    }


    private static final String RAZORPAY_ORDER_ID =
            "order_test_retry_123";

    private PaymentAttemptService.PaymentAttemptResult
    preparedRazorpayAttempt() {

        return new PaymentAttemptService.PaymentAttemptResult(
                ATTEMPT_ID,
                ORDER_ID,
                PaymentProvider.RAZORPAY,
                IDEMPOTENCY_KEY,
                RAZORPAY_ORDER_ID,
                AMOUNT,
                "INR",
                PaymentStatus.PENDING,
                false
        );
    }

    private ProviderPaymentStatus razorpayProviderStatus(
            PaymentStatus status
    ) {
        return new ProviderPaymentStatus(
                RAZORPAY_ORDER_ID,
                status,
                AMOUNT,
                "INR"
        );
    }

    private CheckoutSession resumedRazorpaySession() {

        return new CheckoutSession(
                PaymentProvider.RAZORPAY,
                RAZORPAY_ORDER_ID,
                null,
                "rzp_test_mock",
                Map.of(
                        "orderId", RAZORPAY_ORDER_ID,
                        "amount", String.valueOf(AMOUNT),
                        "currency", "INR"
                )
        );
    }


    @Test
    void shouldInitiateStripeCheckoutSuccessfully() {

        stubPreparedAttempt();

        when(claimService.claim(ATTEMPT_ID)).thenReturn(true);
        when(gatewayRegistry.getGateway(PaymentProvider.STRIPE))
                .thenReturn(gateway);
        when(gateway.createCheckout(any(CheckoutCommand.class)))
                .thenReturn(stripeSession());

        CheckoutSession result = orchestrationService.initiatePayment(
                ORDER_ID, USER_ID, PaymentProvider.STRIPE
        );

        assertEquals("cs_test_123", result.providerOrderId());
        assertEquals(PaymentProvider.STRIPE, result.provider());

        ArgumentCaptor<CheckoutCommand> captor =
                ArgumentCaptor.forClass(CheckoutCommand.class);

        verify(gateway).createCheckout(captor.capture());

        CheckoutCommand command = captor.getValue();

        assertEquals(ATTEMPT_ID, command.attemptId());
        assertEquals(ORDER_ID, command.orderId());
        assertEquals(AMOUNT, command.amountMinor());
        assertEquals("INR", command.currency());
        assertEquals(IDEMPOTENCY_KEY, command.idempotencyKey());

        verify(persistenceService).saveCheckoutResult(
                eq(ATTEMPT_ID), any(CheckoutSession.class)
        );

        verifyNoInteractions(recoveryService);
    }

    @Test
    void shouldPreventDuplicateCheckoutCreation() {

        stubPreparedAttempt();
        when(claimService.claim(ATTEMPT_ID)).thenReturn(false);

        assertThrows(
                IllegalStateException.class,
                () -> orchestrationService.initiatePayment(
                        ORDER_ID, USER_ID, PaymentProvider.STRIPE
                )
        );

        verifyNoInteractions(
                gatewayRegistry, gateway,
                persistenceService, recoveryService
        );
    }

    @Test
    void shouldMarkUnknownWhenGatewayFails() {

        stubPreparedAttempt();

        when(claimService.claim(ATTEMPT_ID)).thenReturn(true);
        when(gatewayRegistry.getGateway(PaymentProvider.STRIPE))
                .thenReturn(gateway);
        when(gateway.createCheckout(any(CheckoutCommand.class)))
                .thenThrow(new RuntimeException("Gateway timeout"));

        assertThrows(
                RuntimeException.class,
                () -> orchestrationService.initiatePayment(
                        ORDER_ID, USER_ID, PaymentProvider.STRIPE
                )
        );

        verify(recoveryService).markUnknown(ATTEMPT_ID);
        verifyNoInteractions(persistenceService);
    }

    @Test
    void shouldAttemptRecoveryWhenPersistenceFails() {

        stubPreparedAttempt();

        when(claimService.claim(ATTEMPT_ID)).thenReturn(true);
        when(gatewayRegistry.getGateway(PaymentProvider.STRIPE))
                .thenReturn(gateway);
        when(gateway.createCheckout(any(CheckoutCommand.class)))
                .thenReturn(stripeSession());

        doThrow(new RuntimeException("Database unavailable"))
                .when(persistenceService)
                .saveCheckoutResult(
                        eq(ATTEMPT_ID), any(CheckoutSession.class)
                );

        assertThrows(
                RuntimeException.class,
                () -> orchestrationService.initiatePayment(
                        ORDER_ID, USER_ID, PaymentProvider.STRIPE
                )
        );

        verify(recoveryService).markUnknown(ATTEMPT_ID);
    }

    @Test
    void shouldNotCallGatewayWhenPreparationFails() {

        when(attemptService.prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.STRIPE
        )).thenThrow(new IllegalStateException("Order is already paid"));

        assertThrows(
                IllegalStateException.class,
                () -> orchestrationService.initiatePayment(
                        ORDER_ID, USER_ID, PaymentProvider.STRIPE
                )
        );

        verifyNoInteractions(
                claimService, gatewayRegistry, gateway,
                persistenceService, recoveryService
        );
    }


    @Test
    void shouldResumeExistingRazorpayCheckoutWithoutCreatingNewOrder() {

        var prepared = preparedRazorpayAttempt();

        when(attemptService.prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
        )).thenReturn(prepared, prepared);

        when(gatewayRegistry.getGateway(PaymentProvider.RAZORPAY))
                .thenReturn(razorpayGateway);

        when(razorpayGateway.getPaymentStatus(RAZORPAY_ORDER_ID))
                .thenReturn(razorpayProviderStatus(PaymentStatus.PENDING));

        when(razorpayGateway.resumeCheckout(
                any(CheckoutCommand.class),
                eq(RAZORPAY_ORDER_ID)
        )).thenReturn(resumedRazorpaySession());

        CheckoutSession result = orchestrationService.initiatePayment(
                ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
        );

        assertEquals(PaymentProvider.RAZORPAY, result.provider());
        assertEquals(RAZORPAY_ORDER_ID, result.providerOrderId());

        verify(razorpayGateway, never())
                .createCheckout(any(CheckoutCommand.class));

        verify(razorpayGateway).resumeCheckout(
                any(CheckoutCommand.class),
                eq(RAZORPAY_ORDER_ID)
        );

        verify(attemptService, times(2)).prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
        );

        verifyNoInteractions(
                claimService, persistenceService, recoveryService
        );
    }

    @Test
    void shouldRejectRetryWhenRazorpayAlreadyCapturedPayment() {

        when(attemptService.prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
        )).thenReturn(preparedRazorpayAttempt());

        when(gatewayRegistry.getGateway(PaymentProvider.RAZORPAY))
                .thenReturn(razorpayGateway);

        when(razorpayGateway.getPaymentStatus(RAZORPAY_ORDER_ID))
                .thenReturn(razorpayProviderStatus(PaymentStatus.CAPTURED));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> orchestrationService.initiatePayment(
                        ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
                )
        );

        assertTrue(exception.getMessage().contains("already captured"));

        verify(razorpayGateway, never())
                .createCheckout(any(CheckoutCommand.class));

        verify(razorpayGateway, never())
                .resumeCheckout(
                        any(CheckoutCommand.class),
                        anyString()
                );

        verifyNoInteractions(
                claimService, persistenceService, recoveryService
        );
    }

    @Test
    void shouldRejectRetryWhenProviderAmountDoesNotMatch() {

        when(attemptService.prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
        )).thenReturn(preparedRazorpayAttempt());

        when(gatewayRegistry.getGateway(PaymentProvider.RAZORPAY))
                .thenReturn(razorpayGateway);

        when(razorpayGateway.getPaymentStatus(RAZORPAY_ORDER_ID))
                .thenReturn(new ProviderPaymentStatus(
                        RAZORPAY_ORDER_ID,
                        PaymentStatus.PENDING,
                        AMOUNT + 100,
                        "INR"
                ));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> orchestrationService.initiatePayment(
                        ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
                )
        );

        assertTrue(exception.getMessage().contains("amount or currency"));

        verify(razorpayGateway, never())
                .resumeCheckout(
                        any(CheckoutCommand.class),
                        anyString()
                );

        verifyNoInteractions(claimService, persistenceService);
    }

    @Test
    void shouldRejectRetryWhenPaymentStateChangesDuringVerification() {

        var original = preparedRazorpayAttempt();

        var changed = new PaymentAttemptService.PaymentAttemptResult(
                ATTEMPT_ID,
                ORDER_ID,
                PaymentProvider.RAZORPAY,
                IDEMPOTENCY_KEY,
                RAZORPAY_ORDER_ID,
                AMOUNT,
                "INR",
                PaymentStatus.CAPTURED,
                false
        );

        when(attemptService.prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
        )).thenReturn(original, changed);

        when(gatewayRegistry.getGateway(PaymentProvider.RAZORPAY))
                .thenReturn(razorpayGateway);

        when(razorpayGateway.getPaymentStatus(RAZORPAY_ORDER_ID))
                .thenReturn(razorpayProviderStatus(PaymentStatus.PENDING));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> orchestrationService.initiatePayment(
                        ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
                )
        );

        assertTrue(exception.getMessage().contains("state changed"));

        verify(attemptService, times(2)).prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
        );

        verify(razorpayGateway, never())
                .resumeCheckout(
                        any(CheckoutCommand.class),
                        anyString()
                );
    }

    @Test
    void shouldRejectRazorpayRetryWhenCustomerIsNotAuthorized() {

        when(attemptService.prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
        )).thenThrow(
                new org.springframework.security.access.AccessDeniedException(
                        "You are not authorized to pay for this order"
                )
        );

        assertThrows(
                org.springframework.security.access.AccessDeniedException.class,
                () -> orchestrationService.initiatePayment(
                        ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
                )
        );

        verifyNoInteractions(
                gatewayRegistry,
                razorpayGateway,
                claimService,
                persistenceService,
                recoveryService
        );
    }

    @Test
    void shouldNotRecreateUnknownRazorpayCheckout() {

        var unknownAttempt = new PaymentAttemptService.PaymentAttemptResult(
                ATTEMPT_ID,
                ORDER_ID,
                PaymentProvider.RAZORPAY,
                IDEMPOTENCY_KEY,
                null,
                AMOUNT,
                "INR",
                PaymentStatus.CREATED,
                false
        );

        when(attemptService.prepareAttempt(
                ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
        )).thenReturn(unknownAttempt);

        when(claimService.claim(ATTEMPT_ID))
                .thenReturn(false);

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> orchestrationService.initiatePayment(
                        ORDER_ID, USER_ID, PaymentProvider.RAZORPAY
                )
        );

        assertTrue(
                exception.getMessage().contains("requires reconciliation")
        );

        verifyNoInteractions(
                gatewayRegistry,
                razorpayGateway,
                persistenceService,
                recoveryService
        );
    }

}
