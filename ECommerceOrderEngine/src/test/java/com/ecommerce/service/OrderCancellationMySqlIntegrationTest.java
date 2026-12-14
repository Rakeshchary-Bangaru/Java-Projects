
package com.ecommerce.service;

import com.ecommerce.model.*;
import com.ecommerce.repository.*;

import com.ecommerce.security.model.AuthProvider;
import com.ecommerce.security.model.Role;
import com.ecommerce.security.model.UserAccount;

import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.service.PaymentAttemptService.PaymentAttemptResult;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class OrderCancellationMySqlIntegrationTest {

    @Autowired
    private OrderCancellationService cancellationService;

    @Autowired
    private SpringDataOrderRepository orderRepository;

    @Autowired
    private SpringDataCustomerRepository customerRepository;

    @Autowired
    private SpringDataProductRepository productRepository;

    @Autowired
    private SpringInventoryService inventoryService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PaymentAttemptService paymentAttemptService;

    @Autowired
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private TestFixture fixture;

    private record TestFixture(
            long userId,
            long customerId,
            long productId,
            long orderId
    ) {}

    private TestFixture createFixture() {

        return transactionTemplate.execute(status -> {

            String unique = UUID.randomUUID().toString();

            UserAccount user = new UserAccount(
                    "cancel-" + unique + "@example.com",
                    "test-password-hash",
                    Role.CUSTOMER,
                    AuthProvider.LOCAL
            );

            entityManager.persist(user);
            entityManager.flush();

            long userId = user.getId();

            long customerId = ThreadLocalRandom.current()
                    .nextLong(3_000_000_000L, 4_000_000_000L);

            long orderId = ThreadLocalRandom.current()
                    .nextLong(4_000_000_000L, 5_000_000_000L);

            Customer customer = new Customer(
                    customerId,
                    "Cancellation Test Customer",
                    "customer-" + unique + "@example.com"
            );

            customer.assignUserAccount(user);

            customerRepository.saveAndFlush(customer);

            Product product = productRepository.saveAndFlush(
                    new Product(
                            "Cancellation Test Keyboard",
                            "Electronics",
                            new BigDecimal("100.00"),
                            "Cancellation integration test product",
                            "TestBrand"
                    )
            );

            long productId = product.getId();

            // Start with 10 units.
            inventoryService.addStock(productId, 10);

            // Simulate the reservation made during checkout.
            inventoryService.reserveStock(productId, 2);

            Order order = new Order.Builder()
                    .id(orderId)
                    .customer(customer)
                    .items(List.of(new OrderItem(product, 2)))
                    .paymentType(PaymentType.values()[0])
                    .build();

            orderRepository.saveAndFlush(order);

            return new TestFixture(
                    userId,
                    customerId,
                    productId,
                    orderId
            );
        });
    }

    private String orderStatus() {

        return jdbc.queryForObject(
                """
                SELECT status
                FROM orders
                WHERE id = ?
                """,
                String.class,
                fixture.orderId()
        );
    }

    private int stock() {

        Integer quantity = jdbc.queryForObject(
                """
                SELECT quantity
                FROM inventory
                WHERE product_id = ?
                """,
                Integer.class,
                fixture.productId()
        );

        return quantity == null ? 0 : quantity;
    }

    // =====================================================
    // TEST 1: SUCCESSFUL CANCELLATION
    // =====================================================

    @Test
    void shouldCancelOrderAndRestoreInventoryAtomically() {

        fixture = createFixture();

        assertEquals("CREATED", orderStatus());
        assertEquals(8, stock());

        var result = cancellationService.cancelUnpaidOrder(
                fixture.orderId(),
                fixture.userId()
        );

        assertEquals(
                OrderCancellationService
                        .CancellationResult.CANCELLED,
                result
        );

        assertEquals("CANCELLED", orderStatus());

        // The reserved two units were returned.
        assertEquals(10, stock());
    }

    // =====================================================
    // TEST 2: REPEATED CANCELLATION
    // =====================================================

    @Test
    void shouldNotRestoreInventoryTwice() {

        fixture = createFixture();

        var first = cancellationService.cancelUnpaidOrder(
                fixture.orderId(),
                fixture.userId()
        );

        assertEquals(
                OrderCancellationService
                        .CancellationResult.CANCELLED,
                first
        );

        assertEquals(10, stock());

        var second = cancellationService.cancelUnpaidOrder(
                fixture.orderId(),
                fixture.userId()
        );

        assertEquals(
                OrderCancellationService
                        .CancellationResult.ALREADY_CANCELLED,
                second
        );

        assertEquals("CANCELLED", orderStatus());

        // Stock must not become 12.
        assertEquals(10, stock());
    }

    // =====================================================
    // TEST 3: INVENTORY FAILURE ROLLBACK
    // =====================================================

    @Test
    void shouldRollbackCancellationWhenInventoryReleaseFails() {

        fixture = createFixture();

        /*
         * Remove the inventory row to simulate an
         * unexpected missing inventory record.
         *
         * The service must not commit CANCELLED if
         * the stock restoration fails.
         */
        jdbc.update(
                """
                DELETE FROM inventory
                WHERE product_id = ?
                """,
                fixture.productId()
        );

        assertThrows(
                IllegalStateException.class,
                () -> cancellationService.cancelUnpaidOrder(
                        fixture.orderId(),
                        fixture.userId()
                )
        );

        // The cancellation status change must roll back.
        assertEquals("CREATED", orderStatus());
    }

    // =====================================================
    // TEST 4: CONCURRENT CANCELLATION
    // =====================================================

    @Test
    void shouldRestoreInventoryOnceUnderConcurrentCancellation()
            throws Exception {

        fixture = createFixture();

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {

            Callable<OrderCancellationService.CancellationResult>
                    task = () -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Cancellation worker timed out"
                    );
                }

                return cancellationService.cancelUnpaidOrder(
                        fixture.orderId(),
                        fixture.userId()
                );
            };

            Future<OrderCancellationService.CancellationResult>
                    first = executor.submit(task);

            Future<OrderCancellationService.CancellationResult>
                    second = executor.submit(task);

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS),
                    "Cancellation workers were not ready"
            );

            start.countDown();

            var result1 = first.get(30, TimeUnit.SECONDS);
            var result2 = second.get(30, TimeUnit.SECONDS);

            var cancelled = OrderCancellationService
                    .CancellationResult.CANCELLED;

            var alreadyCancelled = OrderCancellationService
                    .CancellationResult.ALREADY_CANCELLED;

            assertTrue(
                    (result1 == cancelled
                            && result2 == alreadyCancelled)
                            ||
                            (result2 == cancelled
                                    && result1 == alreadyCancelled)
            );

            assertEquals("CANCELLED", orderStatus());

            // Inventory must be restored exactly once.
            assertEquals(10, stock());

        } finally {

            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            10,
                            TimeUnit.SECONDS
                    ),
                    "Cancellation workers did not terminate"
            );
        }
    }


    @Test
    void shouldPreventCancellationAndPaymentPreparationFromBothSucceeding()
            throws Exception {

        fixture = createFixture();

        assertEquals("CREATED", orderStatus());
        assertEquals(8, stock());

        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {

            Callable<String> cancellationTask = () -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Cancellation task start timed out"
                    );
                }

                try {
                    var result = cancellationService.cancelUnpaidOrder(
                            fixture.orderId(),
                            fixture.userId()
                    );

                    assertEquals(
                            OrderCancellationService
                                    .CancellationResult.CANCELLED,
                            result
                    );

                    return "CANCELLED";

                } catch (IllegalStateException ex) {
                    return "CANCELLATION_REJECTED";
                }
            };

            Callable<String> paymentTask = () -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Payment task start timed out"
                    );
                }

                try {
                    PaymentAttemptResult result =
                            paymentAttemptService.prepareAttempt(
                                    fixture.orderId(),
                                    fixture.userId(),
                                    PaymentProvider.RAZORPAY
                            );

                    assertTrue(result.newlyCreated());

                    return "PAYMENT_PREPARED";

                } catch (IllegalStateException ex) {
                    return "PAYMENT_REJECTED";
                }
            };

            Future<String> cancellationFuture =
                    executor.submit(cancellationTask);

            Future<String> paymentFuture =
                    executor.submit(paymentTask);

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS),
                    "Concurrent workers were not ready"
            );

            start.countDown();

            String cancellationResult =
                    cancellationFuture.get(30, TimeUnit.SECONDS);

            String paymentResult =
                    paymentFuture.get(30, TimeUnit.SECONDS);

            boolean cancellationWon =
                    cancellationResult.equals("CANCELLED")
                            && paymentResult.equals("PAYMENT_REJECTED");

            boolean paymentWon =
                    paymentResult.equals("PAYMENT_PREPARED")
                            && cancellationResult.equals(
                            "CANCELLATION_REJECTED"
                    );

            assertTrue(
                    cancellationWon || paymentWon,
                    "Invalid concurrent results: cancellation="
                            + cancellationResult
                            + ", payment=" + paymentResult
            );

            Integer attemptCount = jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM payment_attempts
                    WHERE order_id = ?
                    """,
                    Integer.class,
                    fixture.orderId()
            );

            if (cancellationWon) {

                // Cancellation must prevent new payment attempts.
                assertEquals("CANCELLED", orderStatus());

                // Stock was restored once.
                assertEquals(10, stock());

                assertEquals(0, attemptCount);

            } else {

                // Payment preparation must prevent cancellation.
                assertEquals("PAYMENT_PENDING", orderStatus());

                // Stock must remain reserved.
                assertEquals(8, stock());

                assertEquals(1, attemptCount);

                String attemptStatus = jdbc.queryForObject(
                        """
                        SELECT status
                        FROM payment_attempts
                        WHERE order_id = ?
                        """,
                        String.class,
                        fixture.orderId()
                );

                assertEquals("CREATED", attemptStatus);
            }

        } finally {

            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            10,
                            TimeUnit.SECONDS
                    ),
                    "Payment/cancellation workers did not terminate"
            );
        }
    }


    // =====================================================
    // TEST DATA CLEANUP
    // =====================================================

    @AfterEach
    void cleanup() {

        if (fixture == null) {
            return;
        }

        transactionTemplate.executeWithoutResult(status -> {

            List<PaymentAttempt> attempts =
                    attemptRepository.findByOrder_IdOrderByIdDesc(
                            fixture.orderId()
                    );

            attemptRepository.deleteAll(attempts);
            attemptRepository.flush();

            orderRepository.deleteById(fixture.orderId());
            orderRepository.flush();

            jdbc.update(
                    """
                    DELETE FROM inventory
                    WHERE product_id = ?
                    """,
                    fixture.productId()
            );

            productRepository.deleteById(fixture.productId());
            productRepository.flush();

            customerRepository.deleteById(fixture.customerId());
            customerRepository.flush();

            UserAccount user = entityManager.find(
                    UserAccount.class,
                    fixture.userId()
            );

            if (user != null) {
                entityManager.remove(user);
            }

            entityManager.flush();
        });
    }
}
