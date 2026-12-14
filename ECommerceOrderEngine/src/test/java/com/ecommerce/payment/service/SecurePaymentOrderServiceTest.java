
package com.ecommerce.payment.service;

import com.ecommerce.model.Customer;
import com.ecommerce.model.Order;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.security.model.UserAccount;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SecurePaymentOrderServiceTest {

    private static final long ORDER_ID = 1001L;
    private static final long USER_ID = 42L;
    private static final long AMOUNT_MINOR = 200099L;

    @Mock
    private SpringDataOrderRepository orderRepository;

    @Mock
    private OrderPaymentAmountCalculator amountCalculator;

    @InjectMocks
    private SecurePaymentOrderService service;

    @Mock
    private Order order;

    @Mock
    private Customer customer;

    @Mock
    private UserAccount userAccount;

    private void stubOrderLookup() {
        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(order.getCustomer())
                .thenReturn(customer);
    }

    private void stubLinkedAccount(long accountId) {
        when(customer.getUserAccount())
                .thenReturn(userAccount);

        when(userAccount.getId())
                .thenReturn(accountId);
    }

    @Test
    void shouldAuthorizeOrderOwner() {

        stubOrderLookup();
        stubLinkedAccount(USER_ID);

        when(order.getId()).thenReturn(ORDER_ID);

        when(amountCalculator.calculateAmountMinor(order))
                .thenReturn(AMOUNT_MINOR);

        var result = service.authorize(ORDER_ID, USER_ID);

        assertEquals(ORDER_ID, result.orderId());
        assertEquals(USER_ID, result.authenticatedUserId());
        assertEquals(AMOUNT_MINOR, result.amountMinor());
        assertEquals("INR", result.currency());

        verify(amountCalculator)
                .calculateAmountMinor(order);
    }

    @Test
    void shouldRejectAnotherCustomer() {

        stubOrderLookup();
        stubLinkedAccount(99L);

        assertThrows(
                AccessDeniedException.class,
                () -> service.authorize(ORDER_ID, USER_ID)
        );

        verifyNoInteractions(amountCalculator);
    }

    @Test
    void shouldRejectLegacyCustomerWithoutUserAccount() {

        stubOrderLookup();

        assertThrows(
                AccessDeniedException.class,
                () -> service.authorize(ORDER_ID, USER_ID)
        );

        verifyNoInteractions(amountCalculator);
    }

    @Test
    void shouldRejectOrderWithoutCustomer() {

        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.of(order));

        assertThrows(
                AccessDeniedException.class,
                () -> service.authorize(ORDER_ID, USER_ID)
        );

        verifyNoInteractions(amountCalculator);
    }

    @Test
    void shouldRejectMissingOrder() {

        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.empty());

        assertThrows(
                IllegalArgumentException.class,
                () -> service.authorize(ORDER_ID, USER_ID)
        );

        verifyNoInteractions(amountCalculator);
    }

    @Test
    void shouldRejectInvalidIdentifiers() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.authorize(0L, USER_ID)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.authorize(ORDER_ID, 0L)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.authorize(-1L, USER_ID)
        );

        verifyNoInteractions(
                orderRepository,
                amountCalculator
        );
    }
}
