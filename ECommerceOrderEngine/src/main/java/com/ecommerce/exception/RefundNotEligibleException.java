
package com.ecommerce.exception;

public class RefundNotEligibleException extends RuntimeException {

    public RefundNotEligibleException(String message) {
        super(message);
    }
}
