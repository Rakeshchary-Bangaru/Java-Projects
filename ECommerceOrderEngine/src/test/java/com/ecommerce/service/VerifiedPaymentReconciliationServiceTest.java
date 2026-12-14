
package com.ecommerce.service;

import com.ecommerce.model.Order;
import com.ecommerce.model.OrderStatus;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.integration.VerifiedPaymentEvent;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VerifiedPaymentReconciliationServiceTest {

    private static final long ORDER_ID = 1795499854873L;
    private static final String RAZORPAY_ORDER =
            "order_U3uB3bXNmxaj7v";
    private static final String PAYMENT_ID =
            "pay_U3uEh3wOALxXwe";

    @Mock
    private SpringDataOrderRepository orderRepository;

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Mock
    private EntityManager entityManager;

    @Mock
    private Order order;

    @Mock
    private PaymentAttempt attempt;

    @InjectMocks
    private VerifiedPaymentReconciliationService service;

    @BeforeEach
    void setUp() {
        // Stubbing is performed in each test to avoid
        // Mockito UnnecessaryStubbingException.
    }

    private VerifiedPaymentEvent capturedEvent(
            String providerOrderId,
            String paymentId,
            long amount,
            String currency) {

        return new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                "reconciliation-test",
                "payment.captured",
                providerOrderId,
                paymentId,
                amount,
                currency,
                PaymentStatus.CAPTURED
        );
    }

    private VerifiedPaymentEvent validEvent() {
        return capturedEvent(
                RAZORPAY_ORDER, PAYMENT_ID, 699900L, "INR"
        );
    }

    private void stubLockedAttempt() {
        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(attemptRepository
                .findByProviderAndProviderOrderIdForUpdate(
                        PaymentProvider.RAZORPAY,
                        RAZORPAY_ORDER))
                .thenReturn(Optional.of(attempt));

        Order linkedOrder = mock(Order.class);
        when(attempt.getOrder()).thenReturn(linkedOrder);
        when(linkedOrder.getId()).thenReturn(ORDER_ID);
        when(attempt.getProviderOrderId())
                .thenReturn(RAZORPAY_ORDER);
    }

    private void stubPaymentDetails() {
        when(attempt.getAmountMinor()).thenReturn(699900L);
        when(attempt.getCurrency()).thenReturn("INR");
    }

    @Test
    void capturedPaymentUpdatesOrderToPaid() {
        stubLockedAttempt();
        stubPaymentDetails();

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.PENDING);
        when(order.getStatus())
                .thenReturn(OrderStatus.PAYMENT_PENDING);

        service.applyCapturedPayment(ORDER_ID, validEvent());

        verify(attempt).markCaptured(PAYMENT_ID);
        verify(order).updateStatus(OrderStatus.PAID);
        verify(entityManager).flush();
    }

    @Test
    void alreadyCapturedSamePaymentIsIdempotent() {
        stubLockedAttempt();
        stubPaymentDetails();

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.CAPTURED);
        when(attempt.getProviderPaymentId())
                .thenReturn(PAYMENT_ID);
        when(order.getStatus()).thenReturn(OrderStatus.PAID);

        assertDoesNotThrow(() ->
                service.applyCapturedPayment(ORDER_ID, validEvent())
        );

        verify(attempt, never()).markCaptured(anyString());
        verify(order, never()).updateStatus(any());
        verify(entityManager, never()).flush();
    }

    @Test
    void amountMismatchRejectsReconciliation() {
        stubLockedAttempt();

        when(attempt.getAmountMinor()).thenReturn(699900L);

        VerifiedPaymentEvent event = capturedEvent(
                RAZORPAY_ORDER, PAYMENT_ID, 100L, "INR"
        );

        assertThrows(IllegalStateException.class, () ->
                service.applyCapturedPayment(ORDER_ID, event)
        );

        verify(attempt, never()).markCaptured(anyString());
        verify(order, never()).updateStatus(any());
    }

    @Test
    void currencyMismatchRejectsReconciliation() {
        stubLockedAttempt();

        when(attempt.getAmountMinor()).thenReturn(699900L);
        when(attempt.getCurrency()).thenReturn("INR");

        VerifiedPaymentEvent event = capturedEvent(
                RAZORPAY_ORDER, PAYMENT_ID, 699900L, "USD"
        );

        assertThrows(IllegalStateException.class, () ->
                service.applyCapturedPayment(ORDER_ID, event)
        );

        verify(attempt, never()).markCaptured(anyString());
    }

    @Test
    void wrongApplicationOrderIsRejected() {
        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(attemptRepository
                .findByProviderAndProviderOrderIdForUpdate(
                        PaymentProvider.RAZORPAY,
                        RAZORPAY_ORDER))
                .thenReturn(Optional.of(attempt));

        Order anotherOrder = mock(Order.class);
        when(attempt.getOrder()).thenReturn(anotherOrder);
        when(anotherOrder.getId()).thenReturn(99999L);

        assertThrows(IllegalStateException.class, () ->
                service.applyCapturedPayment(ORDER_ID, validEvent())
        );

        verify(attempt, never()).markCaptured(anyString());
    }

    @Test
    void conflictingCapturedPaymentIdIsRejected() {
        stubLockedAttempt();
        stubPaymentDetails();

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.CAPTURED);
        when(attempt.getProviderPaymentId())
                .thenReturn("pay_ANOTHER_PAYMENT");

        assertThrows(IllegalStateException.class, () ->
                service.applyCapturedPayment(ORDER_ID, validEvent())
        );

        verify(order, never()).updateStatus(any());
    }

    @Test
    void missingPaymentAttemptIsRejected() {
        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(attemptRepository
                .findByProviderAndProviderOrderIdForUpdate(
                        PaymentProvider.RAZORPAY,
                        RAZORPAY_ORDER))
                .thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, () ->
                service.applyCapturedPayment(ORDER_ID, validEvent())
        );

        verify(order, never()).updateStatus(any());
    }

    @Test
    void paymentWithInvalidStatusIsRejected() {
        stubLockedAttempt();
        stubPaymentDetails();

        when(attempt.getStatus()).thenReturn(PaymentStatus.FAILED);

        assertThrows(IllegalStateException.class, () ->
                service.applyCapturedPayment(ORDER_ID, validEvent())
        );

        verify(attempt, never()).markCaptured(anyString());
    }

    @Test
    void nonPendingOrderIsRejected() {
        stubLockedAttempt();
        stubPaymentDetails();

        when(attempt.getStatus())
                .thenReturn(PaymentStatus.PENDING);
        when(order.getStatus()).thenReturn(OrderStatus.CANCELLED);

        assertThrows(IllegalStateException.class, () ->
                service.applyCapturedPayment(ORDER_ID, validEvent())
        );

        verify(attempt, never()).markCaptured(anyString());
    }
}
