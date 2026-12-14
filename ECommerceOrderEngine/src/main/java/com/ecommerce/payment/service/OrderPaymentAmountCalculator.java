package com.ecommerce.payment.service;

import com.ecommerce.model.Order;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Objects;

@Component
public class OrderPaymentAmountCalculator{

    private static  final BigDecimal PAISE_PER_RUPEE = new BigDecimal("100");

    public long calculateAmountMinor(Order order){
        Objects.requireNonNull(order,"Order is required");

        BigDecimal total = order.calculateTotalAmount();

        if(total.signum() <= 0){
            throw new IllegalArgumentException("Payment amount must be positive");
        }

        return total
                .multiply(PAISE_PER_RUPEE)
                .longValueExact();
    }
}