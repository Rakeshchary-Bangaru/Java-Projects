
package com.ecommerce.service;

import com.ecommerce.model.Customer;
import com.ecommerce.model.Order;
import com.ecommerce.model.OrderStatus;
import com.ecommerce.model.PaymentAttempt;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.payment.service.OrderPaymentAmountCalculator;

import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import com.ecommerce.security.model.UserAccount;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentAttemptServiceTest {

    private static final long ORDER_ID = 1001L;
    private static final long USER_ID = 42L;
    private static final long AMOUNT = 200000L;

    @Mock
    private SpringDataOrderRepository orderRepository;

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Mock
    private OrderPaymentAmountCalculator amountCalculator;

    @Mock
    private Customer customer;

    @Mock
    private UserAccount userAccount;

    @InjectMocks
    private PaymentAttemptService paymentAttemptService;

    private Order order;

    @BeforeEach
    void setUp() {
        order = mock(Order.class);
    }

    // ---------------------------------------------------------
    // TEST HELPERS
    // ---------------------------------------------------------

    private void mockAuthorizedOrder() {

        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(order.getCustomer())
                .thenReturn(customer);

        when(customer.getUserAccount())
                .thenReturn(userAccount);

        when(userAccount.getId())
                .thenReturn(USER_ID);
    }

    private void mockAuthorizedPendingOrder() {

        mockAuthorizedOrder();

        when(order.getStatus())
                .thenReturn(OrderStatus.PAYMENT_PENDING);
    }

    private void mockTrustedAmount() {

        when(amountCalculator.calculateAmountMinor(order))
                .thenReturn(AMOUNT);
    }

    private void mockNoActiveAttempts() {

        when(attemptRepository.findByOrder_IdAndStatusIn(
                eq(ORDER_ID),
                anyList()
        )).thenReturn(List.of());
    }

    private PaymentAttempt mockExistingAttempt(
            PaymentProvider provider) {

        PaymentAttempt attempt = mock(PaymentAttempt.class);

        when(attempt.getProvider())
                .thenReturn(provider);

        return attempt;
    }

    // ---------------------------------------------------------
    // TEST 1: CREATE NEW PAYMENT ATTEMPT
    // ---------------------------------------------------------

    @Test
    void shouldCreateNewPaymentAttempt() {

        mockAuthorizedPendingOrder();
        mockTrustedAmount();
        mockNoActiveAttempts();

        when(order.getId())
                .thenReturn(ORDER_ID);

        when(attemptRepository.save(any(PaymentAttempt.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0)
                );

        var result = paymentAttemptService.prepareAttempt(
                ORDER_ID,
                USER_ID,
                PaymentProvider.STRIPE
        );

        assertTrue(result.newlyCreated());

        assertNotNull(result.attemptId());
        assertNotNull(result.idempotencyKey());

        assertEquals(ORDER_ID, result.orderId());

        assertEquals(
                PaymentProvider.STRIPE,
                result.provider()
        );

        assertEquals(AMOUNT, result.amountMinor());
        assertEquals("INR", result.currency());

        assertEquals(
                PaymentStatus.CREATED,
                result.status()
        );

        assertEquals(
                "checkout-" + result.attemptId(),
                result.idempotencyKey()
        );

        ArgumentCaptor<PaymentAttempt> captor =
                ArgumentCaptor.forClass(PaymentAttempt.class);

        verify(attemptRepository)
                .save(captor.capture());

        PaymentAttempt savedAttempt = captor.getValue();

        assertSame(order, savedAttempt.getOrder());

        assertEquals(
                AMOUNT,
                savedAttempt.getAmountMinor()
        );

        verify(order)
                .updateStatus(OrderStatus.PAYMENT_PENDING);

        verify(amountCalculator)
                .calculateAmountMinor(order);
    }

    // ---------------------------------------------------------
    // TEST 2: REUSE EXISTING PAYMENT ATTEMPT
    // ---------------------------------------------------------

    @Test
    void shouldReuseExistingPaymentAttempt() {

        mockAuthorizedPendingOrder();
        mockTrustedAmount();

        PaymentAttempt existing =
                mockExistingAttempt(PaymentProvider.STRIPE);

        when(existing.getAmountMinor())
                .thenReturn(AMOUNT);

        when(existing.getCurrency())
                .thenReturn("INR");

        when(existing.getAttemptId())
                .thenReturn("ATT-001");

        when(existing.getIdempotencyKey())
                .thenReturn("checkout-ATT-001");

        when(existing.getOrder())
                .thenReturn(order);

        when(order.getId())
                .thenReturn(ORDER_ID);

        when(existing.getStatus())
                .thenReturn(PaymentStatus.PENDING);

        when(attemptRepository.findByOrder_IdAndStatusIn(
                eq(ORDER_ID),
                anyList()
        )).thenReturn(List.of(existing));

        var result = paymentAttemptService.prepareAttempt(
                ORDER_ID,
                USER_ID,
                PaymentProvider.STRIPE
        );

        assertFalse(result.newlyCreated());

        assertEquals("ATT-001", result.attemptId());

        assertEquals(
                "checkout-ATT-001",
                result.idempotencyKey()
        );

        assertEquals(
                PaymentStatus.PENDING,
                result.status()
        );

        assertEquals(AMOUNT, result.amountMinor());

        verify(attemptRepository, never())
                .save(any(PaymentAttempt.class));

        verify(order, never())
                .updateStatus(any());
    }

    // ---------------------------------------------------------
    // TEST 3: REJECT ALREADY PAID ORDER
    // ---------------------------------------------------------

    @Test
    void shouldRejectAlreadyPaidOrder() {

        mockAuthorizedOrder();

        when(order.getStatus())
                .thenReturn(OrderStatus.PAID);

        assertThrows(
                IllegalStateException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        USER_ID,
                        PaymentProvider.STRIPE
                )
        );

        verifyNoInteractions(
                amountCalculator,
                attemptRepository
        );
    }

    // ---------------------------------------------------------
    // TEST 4: REJECT CANCELLED ORDER
    // ---------------------------------------------------------

    @Test
    void shouldRejectCancelledOrder() {

        mockAuthorizedOrder();

        when(order.getStatus())
                .thenReturn(OrderStatus.CANCELLED);

        assertThrows(
                IllegalStateException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        USER_ID,
                        PaymentProvider.STRIPE
                )
        );

        verifyNoInteractions(
                amountCalculator,
                attemptRepository
        );
    }

    // ---------------------------------------------------------
    // TEST 5: REJECT PROVIDER SWITCH
    // ---------------------------------------------------------

    @Test
    void shouldRejectProviderSwitchDuringActiveAttempt() {

        mockAuthorizedPendingOrder();
        mockTrustedAmount();

        PaymentAttempt existing =
                mockExistingAttempt(PaymentProvider.STRIPE);

        when(attemptRepository.findByOrder_IdAndStatusIn(
                eq(ORDER_ID),
                anyList()
        )).thenReturn(List.of(existing));

        assertThrows(
                IllegalStateException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        USER_ID,
                        PaymentProvider.RAZORPAY
                )
        );

        verify(attemptRepository, never())
                .save(any(PaymentAttempt.class));
    }

    // ---------------------------------------------------------
    // TEST 6: REJECT AMOUNT MISMATCH
    // ---------------------------------------------------------

    @Test
    void shouldRejectAmountMismatch() {

        mockAuthorizedPendingOrder();
        mockTrustedAmount();

        PaymentAttempt existing =
                mockExistingAttempt(PaymentProvider.STRIPE);

        when(existing.getAmountMinor())
                .thenReturn(300000L);

        when(attemptRepository.findByOrder_IdAndStatusIn(
                eq(ORDER_ID),
                anyList()
        )).thenReturn(List.of(existing));

        assertThrows(
                IllegalStateException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        USER_ID,
                        PaymentProvider.STRIPE
                )
        );

        verify(attemptRepository, never())
                .save(any(PaymentAttempt.class));
    }

    // ---------------------------------------------------------
    // TEST 7: REJECT CURRENCY MISMATCH
    // ---------------------------------------------------------

    @Test
    void shouldRejectCurrencyMismatch() {

        mockAuthorizedPendingOrder();
        mockTrustedAmount();

        PaymentAttempt existing =
                mockExistingAttempt(PaymentProvider.STRIPE);

        when(existing.getAmountMinor())
                .thenReturn(AMOUNT);

        when(existing.getCurrency())
                .thenReturn("USD");

        when(attemptRepository.findByOrder_IdAndStatusIn(
                eq(ORDER_ID),
                anyList()
        )).thenReturn(List.of(existing));

        assertThrows(
                IllegalStateException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        USER_ID,
                        PaymentProvider.STRIPE
                )
        );

        verify(attemptRepository, never())
                .save(any(PaymentAttempt.class));
    }

    // ---------------------------------------------------------
    // TEST 8: REJECT MULTIPLE ACTIVE ATTEMPTS
    // ---------------------------------------------------------

    @Test
    void shouldRejectMultipleActiveAttempts() {

        mockAuthorizedPendingOrder();
        mockTrustedAmount();

        PaymentAttempt first = mock(PaymentAttempt.class);
        PaymentAttempt second = mock(PaymentAttempt.class);

        when(attemptRepository.findByOrder_IdAndStatusIn(
                eq(ORDER_ID),
                anyList()
        )).thenReturn(List.of(first, second));

        assertThrows(
                IllegalStateException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        USER_ID,
                        PaymentProvider.STRIPE
                )
        );

        verify(attemptRepository, never())
                .save(any(PaymentAttempt.class));
    }

    // ---------------------------------------------------------
    // TEST 9: REJECT MISSING ORDER
    // ---------------------------------------------------------

    @Test
    void shouldRejectMissingOrder() {

        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.empty());

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        USER_ID,
                        PaymentProvider.STRIPE
                )
        );

        verifyNoInteractions(
                amountCalculator,
                attemptRepository
        );
    }

    // ---------------------------------------------------------
    // TEST 10: REJECT INVALID INPUT
    // ---------------------------------------------------------

    @Test
    void shouldRejectInvalidIdentifiersBeforeDatabaseAccess() {

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentAttemptService.prepareAttempt(
                        0L,
                        USER_ID,
                        PaymentProvider.STRIPE
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        0L,
                        PaymentProvider.STRIPE
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentAttemptService.prepareAttempt(
                        -1L,
                        USER_ID,
                        PaymentProvider.STRIPE
                )
        );

        assertThrows(
                NullPointerException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        USER_ID,
                        null
                )
        );

        verifyNoInteractions(
                orderRepository,
                attemptRepository,
                amountCalculator
        );
    }

    // ---------------------------------------------------------
    // TEST 11: REJECT ANOTHER CUSTOMER'S ORDER
    // ---------------------------------------------------------

    @Test
    void shouldRejectPaymentAttemptForAnotherCustomersOrder() {

        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(order.getCustomer())
                .thenReturn(customer);

        when(customer.getUserAccount())
                .thenReturn(userAccount);

        // The order belongs to account 99,
        // but the authenticated account is 42.
        when(userAccount.getId())
                .thenReturn(99L);

        assertThrows(
                AccessDeniedException.class,
                () -> paymentAttemptService.prepareAttempt(
                        ORDER_ID,
                        USER_ID,
                        PaymentProvider.STRIPE
                )
        );

        verifyNoInteractions(
                amountCalculator,
                attemptRepository
        );

        verify(order, never())
                .updateStatus(any());
    }
}
