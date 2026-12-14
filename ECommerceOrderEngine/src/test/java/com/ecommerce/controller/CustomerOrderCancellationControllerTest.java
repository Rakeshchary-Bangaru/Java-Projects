
package com.ecommerce.controller;

import com.ecommerce.service.OrderCancellationService;
import com.ecommerce.service.OrderCancellationService.CancellationResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CustomerOrderCancellationControllerTest {

    @Mock
    private OrderCancellationService cancellationService;

    private CustomerOrderCancellationController controller;

    private static final long ORDER_ID = 123456L;
    private static final long USER_ID = 42L;

    @BeforeEach
    void setUp() {
        controller = new CustomerOrderCancellationController(
                cancellationService
        );
    }

    private Authentication authentication(long userId) {

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "HS256")
                .claim("sub", "test-user")
                .claim("userId", userId)
                .build();

        return new JwtAuthenticationToken(jwt);
    }

    @Test
    void shouldCancelOwnedOrder() {

        when(cancellationService.cancelUnpaidOrder(
                ORDER_ID,
                USER_ID
        )).thenReturn(CancellationResult.CANCELLED);

        var response = controller.cancelOrder(
                ORDER_ID,
                authentication(USER_ID)
        );

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());

        assertEquals(
                ORDER_ID,
                response.getBody().orderId()
        );

        assertEquals(
                "CANCELLED",
                response.getBody().status()
        );

        verify(cancellationService)
                .cancelUnpaidOrder(ORDER_ID, USER_ID);
    }

    @Test
    void shouldReturnAlreadyCancelledWithoutChangingInventory() {

        when(cancellationService.cancelUnpaidOrder(
                ORDER_ID,
                USER_ID
        )).thenReturn(CancellationResult.ALREADY_CANCELLED);

        var response = controller.cancelOrder(
                ORDER_ID,
                authentication(USER_ID)
        );

        assertEquals(200, response.getStatusCode().value());

        assertNotNull(response.getBody());

        assertEquals(
                "ALREADY_CANCELLED",
                response.getBody().status()
        );

        verify(cancellationService, times(1))
                .cancelUnpaidOrder(ORDER_ID, USER_ID);
    }

    @Test
    void shouldPropagateOwnershipAccessDenied() {

        doThrow(new AccessDeniedException(
                "You cannot cancel another customer's order"
        )).when(cancellationService)
                .cancelUnpaidOrder(ORDER_ID, USER_ID);

        assertThrows(
                AccessDeniedException.class,
                () -> controller.cancelOrder(
                        ORDER_ID,
                        authentication(USER_ID)
                )
        );
    }

    @Test
    void shouldRejectCancellationWhenPaymentIsPending() {

        doThrow(new IllegalStateException(
                "Order cannot be cancelled from status: PAYMENT_PENDING"
        )).when(cancellationService)
                .cancelUnpaidOrder(ORDER_ID, USER_ID);

        assertThrows(
                IllegalStateException.class,
                () -> controller.cancelOrder(
                        ORDER_ID,
                        authentication(USER_ID)
                )
        );
    }

    @Test
    void shouldRejectMissingAuthentication() {

        assertThrows(
                IllegalStateException.class,
                () -> controller.cancelOrder(
                        ORDER_ID,
                        null
                )
        );

        verifyNoInteractions(cancellationService);
    }

    @Test
    void shouldRejectJwtWithoutUserId() {

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "HS256")
                .claim("sub", "test-user")
                .build();

        Authentication authentication =
                new JwtAuthenticationToken(jwt);

        assertThrows(
                IllegalStateException.class,
                () -> controller.cancelOrder(
                        ORDER_ID,
                        authentication
                )
        );

        verifyNoInteractions(cancellationService);
    }

    @Test
    void shouldRejectInvalidOrderId() {

        assertThrows(
                IllegalArgumentException.class,
                () -> controller.cancelOrder(
                        -1L,
                        authentication(USER_ID)
                )
        );

        verifyNoInteractions(cancellationService);
    }
}
