
package com.ecommerce.service;

import com.ecommerce.repository.SpringDataOrderRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SpringOrderDeletionSafetyTest {

    @Mock
    private SpringDataOrderRepository orderRepository;

    private SpringOrderService orderService;

    @BeforeEach
    void setUp() {
        orderService = new SpringOrderService(orderRepository);
    }

    @Test
    void shouldRejectDirectOrderDeletion() {

        assertThrows(
                UnsupportedOperationException.class,
                () -> orderService.deleteById(12345L)
        );

        verifyNoInteractions(orderRepository);
    }

    @Test
    void shouldRejectInvalidOrderId() {

        assertThrows(
                IllegalArgumentException.class,
                () -> orderService.deleteById(-1L)
        );

        verifyNoInteractions(orderRepository);
    }
}
