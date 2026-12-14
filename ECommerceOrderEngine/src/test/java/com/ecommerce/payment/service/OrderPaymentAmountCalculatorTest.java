
package com.ecommerce.payment.service;

import com.ecommerce.model.Order;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderPaymentAmountCalculatorTest {

    private final OrderPaymentAmountCalculator calculator =
            new OrderPaymentAmountCalculator();

    @Test
    void shouldConvertRupeesToPaise() {

        Order order = mock(Order.class);

        when(order.calculateTotalAmount())
                .thenReturn(new BigDecimal("2000.99"));

        assertEquals(
                200099L,
                calculator.calculateAmountMinor(order)
        );
    }

    @Test
    void shouldPreserveSmallAmounts() {

        Order order = mock(Order.class);

        when(order.calculateTotalAmount())
                .thenReturn(new BigDecimal("0.01"));

        assertEquals(
                1L,
                calculator.calculateAmountMinor(order)
        );
    }

    @Test
    void shouldRejectZeroAmount() {

        Order order = mock(Order.class);

        when(order.calculateTotalAmount())
                .thenReturn(BigDecimal.ZERO);

        assertThrows(
                IllegalArgumentException.class,
                () -> calculator.calculateAmountMinor(order)
        );
    }

    @Test
    void shouldRejectNegativeAmount() {

        Order order = mock(Order.class);

        when(order.calculateTotalAmount())
                .thenReturn(new BigDecimal("-10.00"));

        assertThrows(
                IllegalArgumentException.class,
                () -> calculator.calculateAmountMinor(order)
        );
    }

    @Test
    void shouldRejectFractionalPaise() {

        Order order = mock(Order.class);

        when(order.calculateTotalAmount())
                .thenReturn(new BigDecimal("10.001"));

        assertThrows(
                ArithmeticException.class,
                () -> calculator.calculateAmountMinor(order)
        );
    }

    @Test
    void shouldRejectAmountOverflow() {

        Order order = mock(Order.class);

        when(order.calculateTotalAmount())
                .thenReturn(
                        new BigDecimal("999999999999999999.99")
                );

        assertThrows(
                ArithmeticException.class,
                () -> calculator.calculateAmountMinor(order)
        );
    }
}
