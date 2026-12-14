package com.ecommerce.exception;

public class OrderCancellationConflictException
        extends IllegalStateException {

    public OrderCancellationConflictException(String message) {
        super(message);
    }
}