package com.ecommerce.payment.service;

import com.ecommerce.model.Customer;
import com.ecommerce.model.Order;
import com.ecommerce.model.OrderStatus;
import com.ecommerce.repository.SpringDataOrderRepository;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SecurePaymentOrderService{
    private final SpringDataOrderRepository orderRepository;
    private final OrderPaymentAmountCalculator amountCalculator;

    public SecurePaymentOrderService(SpringDataOrderRepository orderRepository , OrderPaymentAmountCalculator amountCalculator){
        this.orderRepository = orderRepository;
        this.amountCalculator  = amountCalculator;
    }

    @Transactional(readOnly = true)
    public AuthorizedPaymentOrder authorize(long orderId , long authenticatedUserId){
        if(orderId <= 0 || authenticatedUserId <= 0){
            throw new IllegalArgumentException("Valid order and authenticated user IDs are required");
        }

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found"));

        Customer customer = order.getCustomer();

        if(customer == null ||
            customer.getUserAccount() == null ||
                customer.getUserAccount().getId() != authenticatedUserId){
            throw new AccessDeniedException("You are not authorized to pay for this order");
        }

        long amountMinor = amountCalculator.calculateAmountMinor(order);

        return new AuthorizedPaymentOrder(order.getId(),authenticatedUserId,amountMinor,"INR");
    }

    public record AuthorizedPaymentOrder(
            long orderId,
            long authenticatedUserId,
            long amountMinor,
            String currency
    ){

    }
}