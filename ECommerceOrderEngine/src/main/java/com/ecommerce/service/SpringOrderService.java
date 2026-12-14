package com.ecommerce.service;

import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.Order;
import com.ecommerce.model.OrderStatus;
import com.ecommerce.repository.SpringDataOrderRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
public class SpringOrderService {

    private final SpringDataOrderRepository orderRepository;

    public SpringOrderService(
            SpringDataOrderRepository orderRepository) {

        this.orderRepository = orderRepository;
    }


    @Transactional
    public Order save(Order order) {

        if (order == null) {
            throw new IllegalArgumentException(
                    "Order cannot be null"
            );
        }

        return orderRepository.save(order);
    }


    @Transactional(readOnly = true)
    public Order findByIdOrThrow(
            long id) {

        return orderRepository
                .findDetailedById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Order not found: " + id
                        )
                );
    }


    @Transactional(readOnly = true)
    public List<Order> findAll() {

        return orderRepository.findAllDetailed();
    }



    @Transactional
    public Order updateStatus(long orderId, OrderStatus status) {

        if (orderId <= 0) {
            throw new IllegalArgumentException(
                    "Order ID must be positive"
            );
        }

        if (status == null) {
            throw new IllegalArgumentException(
                    "Order status cannot be null"
            );
        }

        /*
         * Payment and cancellation statuses must only be
         * changed by their dedicated transactional workflows.
         */
        if (status != OrderStatus.PROCESSING
                && status != OrderStatus.SHIPPED
                && status != OrderStatus.DELIVERED) {

            throw new IllegalStateException(
                    "This order status requires a dedicated workflow: "
                            + status
            );
        }

        /*
         * Lock the order to serialize fulfillment updates.
         */
        Order order = orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Order not found: " + orderId
                        )
                );

        OrderStatus current = order.getStatus();

        /*
         * Allow an idempotent request for an already
         * established fulfillment status.
         */
        if (current == status) {
            return order;
        }

        boolean allowed =
                (current == OrderStatus.PAID
                        && status == OrderStatus.PROCESSING)
                        ||
                        (current == OrderStatus.PROCESSING
                                && status == OrderStatus.SHIPPED)
                        ||
                        (current == OrderStatus.SHIPPED
                                && status == OrderStatus.DELIVERED);

        if (!allowed) {
            throw new IllegalStateException(
                    "Invalid order transition: "
                            + current + " -> " + status
            );
        }

        order.updateStatus(status);

        return order;
    }


    @Transactional
    public boolean deleteById(long id) {

        if (id <= 0) {
            throw new IllegalArgumentException(
                    "Order ID must be positive"
            );
        }

        throw new UnsupportedOperationException(
                "Direct order deletion is disabled. "
                        + "Use the dedicated cancellation workflow."
        );
    }

    /*
     * =========================================================
     * CUSTOMER-OWNED ORDER HISTORY
     * ---------------------------------------------------------
     * Returns only orders belonging to the supplied Customer.
     *
     * The controller must obtain customerId from the
     * authenticated UserAccount relationship, never from
     * the browser request.
     * =========================================================
     */
    @Transactional(readOnly = true)
    public List<Order> findByCustomerId(
            long customerId) {

        if (customerId <= 0) {
            throw new IllegalArgumentException(
                    "Customer id must be greater than zero"
            );
        }

        return orderRepository
                .findDetailedByCustomerId(
                        customerId
                );
    }
}