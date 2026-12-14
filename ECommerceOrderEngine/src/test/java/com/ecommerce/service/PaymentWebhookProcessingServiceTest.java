
package com.ecommerce.service;

import com.ecommerce.model.Order;
import com.ecommerce.model.OrderStatus;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentWebhookEvent;
import com.ecommerce.payment.integration.*;
import com.ecommerce.repository.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import jakarta.persistence.EntityManager;

@ExtendWith(MockitoExtension.class)
class PaymentWebhookProcessingServiceTest {

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Mock
    private SpringDataOrderRepository orderRepository;

    @Mock
    private SpringDataPaymentWebhookEventRepository eventRepository;

    @Mock
    private PaymentAttempt attempt;
    @Mock
    private EntityManager entityManager;

    @Mock
    private Order order;

    private PaymentWebhookProcessingService service;

    @BeforeEach
    void setUp() {
        service = new PaymentWebhookProcessingService(
                attemptRepository,
                orderRepository,
                eventRepository,
                entityManager
        );
    }

    private VerifiedPaymentEvent capturedEvent(
            long amount,
            String currency,
            String paymentId) {

        return new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                "evt_001",
                "payment.captured",
                "order_rzp_001",
                paymentId,
                amount,
                currency,
                PaymentStatus.CAPTURED
        );
    }



    private VerifiedPaymentEvent failedEvent(
            long amount,
            String currency,
            String paymentId
    ) {
        return new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                "evt_failed_001",
                "payment.failed",
                "order_rzp_001",
                paymentId,
                amount,
                currency,
                PaymentStatus.FAILED
        );
    }


    private void mockLookup() {

        when(attemptRepository.findByProviderAndProviderOrderId(
                PaymentProvider.RAZORPAY,
                "order_rzp_001"
        )).thenReturn(Optional.of(attempt));

        when(attempt.getOrder()).thenReturn(order);
        when(order.getId()).thenReturn(100L);

        when(orderRepository.findByIdForUpdate(100L))
                .thenReturn(Optional.of(order));

        when(attemptRepository
                .findByProviderAndProviderOrderIdForUpdate(
                        PaymentProvider.RAZORPAY,
                        "order_rzp_001"
                ))
                .thenReturn(Optional.of(attempt));

        when(attempt.getProvider())
                .thenReturn(PaymentProvider.RAZORPAY);

        when(attempt.getProviderOrderId())
                .thenReturn("order_rzp_001");
    }

    @Test
    void shouldCaptureValidPaymentAndMarkOrderPaid() {

        mockLookup();

        when(attempt.getAmountMinor()).thenReturn(200000L);
        when(attempt.getCurrency()).thenReturn("INR");
        when(attempt.getStatus()).thenReturn(PaymentStatus.PENDING);
        when(order.getStatus()).thenReturn(OrderStatus.PAYMENT_PENDING);

        service.processCapturedPayment(
                capturedEvent(200000L, "INR", "pay_001")
        );

        verify(attempt).markCaptured("pay_001");
        verify(order).updateStatus(OrderStatus.PAID);
        verify(eventRepository).saveAndFlush(
                any(PaymentWebhookEvent.class)
        );
    }

    @Test
    void shouldRejectIncorrectPaymentAmount() {

        mockLookup();

        when(attempt.getAmountMinor()).thenReturn(200000L);

        assertThrows(
                IllegalStateException.class,
                () -> service.processCapturedPayment(
                        capturedEvent(900000L, "INR", "pay_001")
                )
        );

        verify(attempt, never()).markCaptured(anyString());
        verify(order, never()).updateStatus(any());
        verifyNoInteractions(eventRepository);
    }

    @Test
    void shouldRejectIncorrectCurrency() {

        mockLookup();

        when(attempt.getAmountMinor()).thenReturn(200000L);
        when(attempt.getCurrency()).thenReturn("INR");

        assertThrows(
                IllegalStateException.class,
                () -> service.processCapturedPayment(
                        capturedEvent(200000L, "USD", "pay_001")
                )
        );

        verify(attempt, never()).markCaptured(anyString());
        verify(order, never()).updateStatus(any());
        verifyNoInteractions(eventRepository);
    }

    @Test
    void shouldRejectConflictingCapturedPaymentId() {

        mockLookup();

        when(attempt.getAmountMinor()).thenReturn(200000L);
        when(attempt.getCurrency()).thenReturn("INR");
        when(attempt.getStatus()).thenReturn(PaymentStatus.CAPTURED);
        when(attempt.getProviderPaymentId()).thenReturn("pay_original");

        assertThrows(
                IllegalStateException.class,
                () -> service.processCapturedPayment(
                        capturedEvent(200000L, "INR", "pay_different")
                )
        );

        verify(order, never()).updateStatus(any());
        verifyNoInteractions(eventRepository);
    }

    @Test
    void shouldHandleRepeatedCaptureWithoutChangingOrder() {

        mockLookup();

        when(attempt.getAmountMinor()).thenReturn(200000L);
        when(attempt.getCurrency()).thenReturn("INR");
        when(attempt.getStatus()).thenReturn(PaymentStatus.CAPTURED);
        when(attempt.getProviderPaymentId()).thenReturn("pay_001");
        when(order.getStatus()).thenReturn(OrderStatus.PAID);

        service.processCapturedPayment(
                capturedEvent(200000L, "INR", "pay_001")
        );

        verify(attempt, never()).markCaptured(anyString());
        verify(order, never()).updateStatus(any());
        verify(eventRepository).saveAndFlush(
                any(PaymentWebhookEvent.class)
        );
    }


    @Test
    void shouldRecordFailedPaymentWithoutCancellingOrder() {

        mockLookup();

        when(attempt.getAmountMinor()).thenReturn(200000L);
        when(attempt.getCurrency()).thenReturn("INR");
        when(attempt.getStatus()).thenReturn(PaymentStatus.PENDING);
        when(order.getStatus()).thenReturn(OrderStatus.PAYMENT_PENDING);

        service.processFailedPayment(
                failedEvent(200000L, "INR", "pay_failed_001")
        );

        verify(attempt, never()).markFailed();
        verify(attempt, never()).markCaptured(anyString());
        verify(order, never()).updateStatus(any());

        var captor = org.mockito.ArgumentCaptor.forClass(
                PaymentWebhookEvent.class
        );

        verify(eventRepository).saveAndFlush(captor.capture());

        PaymentWebhookEvent saved = captor.getValue();

        assertEquals("payment.failed", saved.getEventType());
        assertEquals(
                PaymentProvider.RAZORPAY,
                saved.getProvider()
        );
        assertEquals(
                WebhookProcessingStatus.PROCESSED,
                saved.getProcessingStatus()
        );
        assertNotNull(saved.getProcessedAt());
    }

    @Test
    void shouldRecordLateFailureWithoutRevertingPaidOrder() {

        mockLookup();

        when(attempt.getAmountMinor()).thenReturn(200000L);
        when(attempt.getCurrency()).thenReturn("INR");
        when(attempt.getStatus()).thenReturn(PaymentStatus.CAPTURED);
        when(order.getStatus()).thenReturn(OrderStatus.PAID);

        service.processFailedPayment(
                failedEvent(200000L, "INR", "pay_failed_old")
        );

        verify(attempt, never()).markFailed();
        verify(attempt, never()).markCaptured(anyString());
        verify(order, never()).updateStatus(any());

        verify(eventRepository).saveAndFlush(
                any(PaymentWebhookEvent.class)
        );
    }

    @Test
    void shouldRejectFailedPaymentWithIncorrectAmount() {

        mockLookup();

        when(attempt.getAmountMinor()).thenReturn(200000L);

        assertThrows(
                IllegalStateException.class,
                () -> service.processFailedPayment(
                        failedEvent(
                                999000L,
                                "INR",
                                "pay_failed_mismatch"
                        )
                )
        );

        verifyNoInteractions(eventRepository);
        verify(order, never()).updateStatus(any());
        verify(attempt, never()).markFailed();
    }

    @Test
    void shouldRejectFailedPaymentWithUnknownProviderOrder() {

        when(attemptRepository.findByProviderAndProviderOrderId(
                PaymentProvider.RAZORPAY,
                "order_rzp_001"
        )).thenReturn(Optional.empty());

        assertThrows(
                IllegalStateException.class,
                () -> service.processFailedPayment(
                        failedEvent(
                                200000L,
                                "INR",
                                "pay_failed_unknown"
                        )
                )
        );

        verifyNoInteractions(
                orderRepository,
                eventRepository,
                order,
                entityManager
        );
    }

    @Test
    void shouldPropagateDatabaseFailureWhenRecordingFailedPayment() {

        mockLookup();

        when(attempt.getAmountMinor()).thenReturn(200000L);
        when(attempt.getCurrency()).thenReturn("INR");
        when(attempt.getStatus()).thenReturn(PaymentStatus.PENDING);
        when(order.getStatus()).thenReturn(OrderStatus.PAYMENT_PENDING);

        doThrow(new org.springframework.dao.DataIntegrityViolationException(
                "Database insert failed"
        )).when(eventRepository).saveAndFlush(
                any(PaymentWebhookEvent.class)
        );

        assertThrows(
                org.springframework.dao.DataIntegrityViolationException.class,
                () -> service.processFailedPayment(
                        failedEvent(
                                200000L,
                                "INR",
                                "pay_failed_db"
                        )
                )
        );

        verify(attempt, never()).markFailed();
        verify(order, never()).updateStatus(any());
    }



}
