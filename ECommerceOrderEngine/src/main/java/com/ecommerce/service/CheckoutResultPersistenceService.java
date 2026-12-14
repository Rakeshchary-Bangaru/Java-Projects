package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.CheckoutSession;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckoutResultPersistenceService{
    private final SpringDataPaymentAttemptRepository attemptRepository;

    public CheckoutResultPersistenceService(SpringDataPaymentAttemptRepository attemptRepository){
        this.attemptRepository = attemptRepository;
    }

    @Transactional
    public void saveCheckoutResult(String attemptId , CheckoutSession session){
        if(attemptId == null || attemptId.isBlank()){
            throw new IllegalArgumentException("Payment attempt ID is required");
        }

        if(session == null){
            throw new IllegalArgumentException("Checkout session is required");
        }

        PaymentAttempt attempt = attemptRepository
                .findByAttemptIdForUpdate(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Payment attempt is not found"));
        if(session.provider() != attempt.getProvider()){
            throw new IllegalStateException("Checkout provider does not match payment attempt");
        }

        attempt.completeCheckoutCreation(session.providerOrderId());
    }
}