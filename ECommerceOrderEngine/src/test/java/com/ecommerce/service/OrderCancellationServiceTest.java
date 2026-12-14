
package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.*;
import com.ecommerce.repository.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderCancellationServiceTest {

    @Mock
    private SpringDataOrderRepository orderRepository;

    @Mock
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Mock
    private SpringInventoryService inventoryService;

    @Mock
    private Order order;

    @Mock(answer = Answers.RETURNS_DEEP_STUBS)
    private Customer customer;

    @Mock
    private OrderItem item;

    @Mock
    private Product product;

    private OrderCancellationService service;

    private static final long ORDER_ID = 100L;
    private static final long USER_ID = 42L;
    private static final long PRODUCT_ID = 88L;

    @BeforeEach
    void setUp() {
        service = new OrderCancellationService(
                orderRepository,
                attemptRepository,
                inventoryService
        );
    }

    private void mockOwnedOrder(OrderStatus status) {

        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(order.getCustomer()).thenReturn(customer);
        when(customer.getUserAccount().getId())
                .thenReturn(USER_ID);

        when(order.getStatus()).thenReturn(status);
    }

    private void mockEligibleOrder() {

        mockOwnedOrder(OrderStatus.CREATED);

        when(attemptRepository
                .findByOrder_IdOrderByIdDesc(ORDER_ID))
                .thenReturn(List.of());

        when(order.getItems()).thenReturn(List.of(item));
        when(item.getProduct()).thenReturn(product);
        when(product.getId()).thenReturn(PRODUCT_ID);
        when(item.getQuantity()).thenReturn(2);
    }

    @Test
    void shouldCancelEligibleOrderAndRestoreInventory() {

        mockEligibleOrder();

        var result = service.cancelUnpaidOrder(
                ORDER_ID,
                USER_ID
        );

        assertEquals(
                OrderCancellationService.CancellationResult.CANCELLED,
                result
        );

        InOrder sequence = inOrder(
                orderRepository,
                inventoryService
        );

        sequence.verify(orderRepository)
                .findByIdForUpdate(ORDER_ID);

        sequence.verify(orderRepository)
                .saveAndFlush(order);

        sequence.verify(inventoryService)
                .releaseStock(PRODUCT_ID, 2);

        verify(order).updateStatus(OrderStatus.CANCELLED);

        verify(inventoryService, times(1))
                .releaseStock(PRODUCT_ID, 2);
    }

    @Test
    void shouldNotReleaseInventoryAgainForCancelledOrder() {

        mockOwnedOrder(OrderStatus.CANCELLED);

        var result = service.cancelUnpaidOrder(
                ORDER_ID,
                USER_ID
        );

        assertEquals(
                OrderCancellationService
                        .CancellationResult.ALREADY_CANCELLED,
                result
        );

        verifyNoInteractions(
                attemptRepository,
                inventoryService
        );

        verify(orderRepository, never())
                .saveAndFlush(any(Order.class));
    }

    @Test
    void shouldRejectOrderWithExistingPaymentAttempt() {

        mockOwnedOrder(OrderStatus.CREATED);

        when(attemptRepository
                .findByOrder_IdOrderByIdDesc(ORDER_ID))
                .thenReturn(List.of(mock(PaymentAttempt.class)));

        assertThrows(
                IllegalStateException.class,
                () -> service.cancelUnpaidOrder(
                        ORDER_ID,
                        USER_ID
                )
        );

        verifyNoInteractions(inventoryService);

        verify(order, never())
                .updateStatus(OrderStatus.CANCELLED);
    }

    @Test
    void shouldRejectPaymentPendingOrder() {

        mockOwnedOrder(OrderStatus.PAYMENT_PENDING);

        assertThrows(
                IllegalStateException.class,
                () -> service.cancelUnpaidOrder(
                        ORDER_ID,
                        USER_ID
                )
        );

        verifyNoInteractions(
                attemptRepository,
                inventoryService
        );
    }


    @Test
    void shouldRejectUnauthorizedCustomer() {

        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(order));

        when(order.getCustomer()).thenReturn(customer);

        when(customer.getUserAccount().getId())
                .thenReturn(USER_ID);

        assertThrows(
                AccessDeniedException.class,
                () -> service.cancelUnpaidOrder(
                        ORDER_ID,
                        999L
                )
        );

        verify(orderRepository)
                .findByIdForUpdate(ORDER_ID);

        verify(order, never()).getStatus();

        verifyNoInteractions(
                attemptRepository,
                inventoryService
        );
    }


    @Test
    void shouldRejectMissingOrder() {

        when(orderRepository.findByIdForUpdate(ORDER_ID))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.cancelUnpaidOrder(
                        ORDER_ID,
                        USER_ID
                )
        );

        verifyNoInteractions(
                attemptRepository,
                inventoryService
        );
    }

    @Test
    void shouldPropagateInventoryReleaseFailure() {

        mockEligibleOrder();

        doThrow(new IllegalStateException(
                "Inventory release failed"
        )).when(inventoryService)
                .releaseStock(PRODUCT_ID, 2);

        assertThrows(
                IllegalStateException.class,
                () -> service.cancelUnpaidOrder(
                        ORDER_ID,
                        USER_ID
                )
        );

        verify(orderRepository).saveAndFlush(order);
        verify(inventoryService)
                .releaseStock(PRODUCT_ID, 2);
    }
}
