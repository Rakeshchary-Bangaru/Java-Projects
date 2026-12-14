package com.ecommerce.payment.integration;

/**
 * Indicates checkout failed before an external provider
 * request was attempted.
 */

public class CheckoutConfigurationException extends IllegalStateException{
    public CheckoutConfigurationException(String message){
        super(message);
    }
}