package com.ecommerce.service;

import com.ecommerce.model.Order;
import com.ecommerce.model.OrderStatus;
import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import com.ecommerce.model.Customer;


import com.ecommerce.payment.service.OrderPaymentAmountCalculator;


import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
public class PaymentAttemptService{
    private static final String PAYMENT_CURRENCY = "INR";

    private static final List<PaymentStatus> ACTIVE_STATUSES =
            List.of(
                    PaymentStatus.CREATED,
                    PaymentStatus.PENDING,
                    PaymentStatus.AUTHORIZED
            );

    private final SpringDataOrderRepository orderRepository;
    private final SpringDataPaymentAttemptRepository attemptRepository;
    private final OrderPaymentAmountCalculator amountCalculator;

    public PaymentAttemptService(
            SpringDataOrderRepository orderRepository,
            SpringDataPaymentAttemptRepository attemptRepository,
            OrderPaymentAmountCalculator amountCalculator
    ){
        this.orderRepository = orderRepository;
        this.attemptRepository = attemptRepository;
        this.amountCalculator = amountCalculator;
    }

    @Transactional
    public PaymentAttemptResult prepareAttempt(long orderId , long authenticatedUserId , PaymentProvider provider){
        if(orderId <= 0 || authenticatedUserId <= 0){
            throw new IllegalArgumentException("Valid order and user IDs are required");
        }

        Objects.requireNonNull(provider , "Payment provider is required");

        Order order = orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found"));

        Customer customer = order.getCustomer();

        if(customer == null ||
                customer.getUserAccount() == null ||
                customer.getUserAccount().getId()
                    != authenticatedUserId
        ){
            throw new AccessDeniedException("You are not authorized to pay for this order");
        }

        OrderStatus orderStatus = order.getStatus();

        if(orderStatus == OrderStatus.PAID ||
            orderStatus == OrderStatus.PROCESSING ||
               orderStatus == OrderStatus.SHIPPED ||
               orderStatus == OrderStatus.DELIVERED ||
               orderStatus == OrderStatus.CANCELLED
        ){
            throw new IllegalStateException("Order cannot accept payment in status: " + orderStatus);

        }

        long amountMinor = amountCalculator.calculateAmountMinor(order);

        List<PaymentAttempt> activeAttempts = attemptRepository.findByOrder_IdAndStatusIn(orderId , ACTIVE_STATUSES);

        if(activeAttempts.size() > 1){
            throw new IllegalStateException("Multiple active payment require reconciliation");
        }

        if(!activeAttempts.isEmpty()){
            PaymentAttempt existing = activeAttempts.get(0);

            if(existing.getProvider() != provider){
                throw new IllegalStateException("An active attempt exists for another provider");
            }

            if(existing.getAmountMinor() != amountMinor || !PAYMENT_CURRENCY.equals(existing.getCurrency())){
                throw new IllegalStateException("Existing payment attempt amount or currency mismatch");
            }
            return toResult(existing,false);
        }

        PaymentAttempt attempt  = new PaymentAttempt(
                order,
                provider,
                amountMinor,
                PAYMENT_CURRENCY
        );

        PaymentAttempt saved = attemptRepository.save(attempt);

        order.updateStatus(OrderStatus.PAYMENT_PENDING);

        return toResult(saved , true);


    }

    private PaymentAttemptResult toResult(PaymentAttempt attempt , boolean newlyCreated){
        return new PaymentAttemptResult(
                attempt.getAttemptId(),
                attempt.getOrder().getId(),
                attempt.getProvider(),
                attempt.getIdempotencyKey(),
                attempt.getProviderOrderId(),
                attempt.getAmountMinor(),
                attempt.getCurrency(),
                attempt.getStatus(),
                newlyCreated
        );
    }

    public record PaymentAttemptResult(
            String attemptId,
            long orderId,
            PaymentProvider provider,
            String idempotencyKey,
            String providerOrderId,
            long amountMinor,
            String currency,
            PaymentStatus status,
            boolean newlyCreated
    ){}
}