
package com.ecommerce.service;

import com.ecommerce.exception.OrderCancellationConflictException;
import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.model.Customer;
import com.ecommerce.model.Order;
import com.ecommerce.model.OrderItem;
import com.ecommerce.model.OrderStatus;
import com.ecommerce.repository.SpringDataOrderRepository;
import com.ecommerce.repository.SpringDataPaymentAttemptRepository;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class OrderCancellationService {

    private final SpringDataOrderRepository orderRepository;
    private final SpringDataPaymentAttemptRepository attemptRepository;
    private final SpringInventoryService inventoryService;

    public OrderCancellationService(
            SpringDataOrderRepository orderRepository,
            SpringDataPaymentAttemptRepository attemptRepository,
            SpringInventoryService inventoryService
    ) {
        this.orderRepository = orderRepository;
        this.attemptRepository = attemptRepository;
        this.inventoryService = inventoryService;
    }

    public enum CancellationResult {
        CANCELLED,
        ALREADY_CANCELLED
    }

    /**
     * Cancels an unpaid order that has never initiated
     * an external payment attempt.
     *
     * Both the order update and inventory restoration
     * are committed in the same database transaction.
     *
     * Payment attempts are created under the same order
     * lock by PaymentAttemptService.
     */
    @Transactional
    public CancellationResult cancelUnpaidOrder(
            long orderId,
            long authenticatedUserId
    ) {

        if (orderId <= 0 || authenticatedUserId <= 0) {
            throw new IllegalArgumentException(
                    "Valid order and user IDs are required"
            );
        }

        /*
         * STEP 1: Acquire the order lock first.
         *
         * This serializes cancellation with payment-attempt
         * preparation and concurrent cancellation requests.
         */
        Order order = orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Order not found: " + orderId
                        )
                );

        /*
         * STEP 2: Verify customer ownership.
         *
         * authenticatedUserId must come from the server's
         * verified JWT/security context.
         */
        Customer customer = order.getCustomer();

        if (customer == null
                || customer.getUserAccount() == null
                || customer.getUserAccount().getId()
                != authenticatedUserId) {

            throw new AccessDeniedException(
                    "You cannot cancel another customer's order"
            );
        }

        /*
         * STEP 3: Handle an already-cancelled order.
         *
         * No inventory changes may occur on a retry.
         */
        if (order.getStatus() == OrderStatus.CANCELLED) {
            return CancellationResult.ALREADY_CANCELLED;
        }

        /*
         * STEP 4: Only CREATED orders are eligible for
         * this first version of unpaid cancellation.
         */

        if (order.getStatus() != OrderStatus.CREATED) {
            throw new OrderCancellationConflictException(
                    "Order cannot be cancelled from status: "
                            + order.getStatus()
            );
        }

        if (!attemptRepository
                .findByOrder_IdOrderByIdDesc(orderId)
                .isEmpty()) {

            throw new OrderCancellationConflictException(
                    "Order has payment attempts and cannot "
                            + "be cancelled safely"
            );
        }

        /*
         * STEP 6: Take a snapshot of purchased quantities
         * before inventory updates clear the persistence
         * context.
         */
        List<StockRelease> releases = order.getItems()
                .stream()
                .map(this::toStockRelease)
                .toList();

        if (releases.isEmpty()) {
            throw new IllegalStateException(
                    "Cannot cancel an order without items"
            );
        }

        /*
         * STEP 7: Persist cancellation before restoring
         * inventory.
         *
         * SpringDataInventoryRepository currently uses
         * clearAutomatically = true on its modifying queries.
         *
         * saveAndFlush makes the order transition durable
         * within this transaction before the persistence
         * context is cleared.
         *
         * It is NOT committed until this method returns.
         */
        order.updateStatus(OrderStatus.CANCELLED);
        orderRepository.saveAndFlush(order);

        /*
         * STEP 8: Restore stock.
         *
         * SpringInventoryService joins this transaction.
         *
         * If any release fails, Spring rolls back both
         * the order update and previous stock releases.
         */
        for (StockRelease release : releases) {
            inventoryService.releaseStock(
                    release.productId(),
                    release.quantity()
            );
        }

        return CancellationResult.CANCELLED;
    }

    private StockRelease toStockRelease(OrderItem item) {

        if (item == null || item.getProduct() == null
                || item.getProduct().getId() <= 0
                || item.getQuantity() <= 0) {

            throw new IllegalStateException(
                    "Order contains invalid inventory data"
            );
        }

        return new StockRelease(
                item.getProduct().getId(),
                item.getQuantity()
        );
    }

    private record StockRelease(
            long productId,
            int quantity
    ) {}
}
