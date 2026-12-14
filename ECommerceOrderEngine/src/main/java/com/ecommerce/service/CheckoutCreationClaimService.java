package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckoutCreationClaimService{
    private final SpringDataPaymentAttemptRepository attemptRepository;

    public CheckoutCreationClaimService( SpringDataPaymentAttemptRepository attemptRepository){
        this.attemptRepository = attemptRepository;
    }

    @Transactional
    public boolean claim(String attemptId){
        if(attemptId == null || attemptId.isBlank()){
            throw new IllegalArgumentException("Payment attempt ID is required");
        }

        PaymentAttempt attempt = attemptRepository
                .findByAttemptIdForUpdate(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Payment attempt not found"));

        return attempt.claimCheckoutCreation();
    }
}