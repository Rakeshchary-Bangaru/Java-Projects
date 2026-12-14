
package com.ecommerce.controller;

import com.ecommerce.service.OrderCancellationService;
import com.ecommerce.service.OrderCancellationService.CancellationResult;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/customer/orders")
public class CustomerOrderCancellationController {

    private final OrderCancellationService cancellationService;

    public CustomerOrderCancellationController(
            OrderCancellationService cancellationService
    ) {
        this.cancellationService = cancellationService;
    }

    @PostMapping("/{orderId}/cancel")
    @PreAuthorize("hasAuthority('CHECKOUT_CREATE')")
    public ResponseEntity<CancellationResponse> cancelOrder(
            @PathVariable long orderId,
            Authentication authentication
    ) {

        if (orderId <= 0) {
            throw new IllegalArgumentException(
                    "Valid order ID is required"
            );
        }

        long authenticatedUserId =
                extractUserAccountId(authentication);

        CancellationResult result =
                cancellationService.cancelUnpaidOrder(
                        orderId,
                        authenticatedUserId
                );

        return ResponseEntity.ok(
                new CancellationResponse(
                        orderId,
                        result.name()
                )
        );
    }

    private long extractUserAccountId(
            Authentication authentication
    ) {

        if (authentication == null
                || !(authentication.getPrincipal() instanceof Jwt jwt)) {

            throw new IllegalStateException(
                    "Authenticated JWT is required"
            );
        }

        Number userId = jwt.getClaim("userId");

        if (userId == null || userId.longValue() <= 0) {
            throw new IllegalStateException(
                    "Authenticated token does not contain "
                            + "a valid userId"
            );
        }

        return userId.longValue();
    }

    public record CancellationResponse(
            long orderId,
            String status
    ) {}
}
