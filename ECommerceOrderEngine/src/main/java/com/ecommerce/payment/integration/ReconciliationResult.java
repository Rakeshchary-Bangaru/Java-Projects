package com.ecommerce.payment.integration;

public record ReconciliationResult(ReconciliationOutcome outcome ,
                                   String providerOrderId,
                                   String message){
    public ReconciliationResult{
        if(outcome == null){
            throw new IllegalArgumentException("Reconciliation outcome is required");
        }

        if(outcome == ReconciliationOutcome.FOUND && (providerOrderId == null || providerOrderId.isBlank())){
            throw new IllegalArgumentException("FOUND requires a provider checkout ID");
        }
    }
}