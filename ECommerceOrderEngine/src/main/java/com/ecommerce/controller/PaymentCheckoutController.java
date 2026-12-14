package com.ecommerce.controller;

import com.ecommerce.payment.dto.PaymentInitiationRequest;
import com.ecommerce.payment.integration.CheckoutSession;
import com.ecommerce.service.PaymentOrchestrationService;

import jakarta.validation.Valid;

import okhttp3.Response;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/api/payments")
public class PaymentCheckoutController{
    private final PaymentOrchestrationService orchestrationService;

    public PaymentCheckoutController(PaymentOrchestrationService orchestrationService){
        this.orchestrationService = orchestrationService;
    }

    @PostMapping("/orders/{orderId}/checkout")
    @PreAuthorize("hasAuthority('CHECKOUT_CREATE')")
    public ResponseEntity<CheckoutSession> initiatePayment(
            @PathVariable long orderId,
            @Valid @RequestBody PaymentInitiationRequest request,
            Authentication authentication
    ){
        if(orderId <= 0){
            throw new IllegalArgumentException("Valid order ID is required");
        }

        if(authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)){
            throw new IllegalStateException("Authenticated JWT is required");
        }

        Number userIdClaim = jwt.getClaim("userId");

        if(userIdClaim == null){
            throw new IllegalStateException("Authenticated token does not contain userId");
        }

        long authenticateUserId = userIdClaim.longValue();

        CheckoutSession session = orchestrationService.initiatePayment(
                orderId,
                authenticateUserId,
                request.provider()
        );

        return ResponseEntity.ok(session);
    }

}