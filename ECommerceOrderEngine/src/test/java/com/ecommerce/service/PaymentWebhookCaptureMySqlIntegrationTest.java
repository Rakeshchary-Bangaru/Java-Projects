
package com.ecommerce.service;

import com.ecommerce.model.*;
import com.ecommerce.payment.integration.*;
import com.ecommerce.repository.*;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.concurrent.*;
import com.ecommerce.service.PaymentWebhookCoordinator.ProcessingResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class PaymentWebhookCaptureMySqlIntegrationTest {

    @Autowired
    private PaymentWebhookProcessingService processingService;

    @Autowired
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Autowired
    private SpringDataOrderRepository orderRepository;

    @Autowired
    private SpringDataProductRepository productRepository;

    @Autowired
    private SpringDataCustomerRepository customerRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private PaymentWebhookCoordinator coordinator;

    @Autowired
    private JdbcTemplate jdbc;

    private TestFixture fixture;

    private record TestFixture(
            Product product,
            Customer customer,
            long orderId,
            String attemptId,
            String providerOrderId,
            String eventId
    ) {}

    private TestFixture createFixture() {

        return transactionTemplate.execute(status -> {

            long customerId = ThreadLocalRandom.current()
                    .nextLong(1_000_000_000L, 2_000_000_000L);

            long orderId = ThreadLocalRandom.current()
                    .nextLong(2_000_000_000L, 3_000_000_000L);

            String unique = UUID.randomUUID().toString();

            Product product = productRepository.saveAndFlush(
                    new Product(
                            "Webhook Test Keyboard",
                            "Electronics",
                            new BigDecimal("100.00"),
                            "Product for webhook integration testing",
                            "TestBrand"
                    )
            );

            Customer customer = customerRepository.saveAndFlush(
                    new Customer(
                            customerId,
                            "Webhook Test Customer",
                            "webhook-" + unique + "@example.com"
                    )
            );

            Order order = new Order.Builder()
                    .id(orderId)
                    .customer(customer)
                    .items(List.of(new OrderItem(product, 2)))
                    .paymentType(PaymentType.values()[0])
                    .build();

            order.updateStatus(OrderStatus.PAYMENT_PENDING);

            orderRepository.saveAndFlush(order);

            PaymentAttempt attempt = new PaymentAttempt(
                    order,
                    PaymentProvider.RAZORPAY,
                    20000L,
                    "INR"
            );

            assertTrue(attempt.claimCheckoutCreation());

            String providerOrderId = "order_test_" + unique;

            attempt.completeCheckoutCreation(providerOrderId);

            attemptRepository.saveAndFlush(attempt);

            return new TestFixture(
                    product,
                    customer,
                    orderId,
                    attempt.getAttemptId(),
                    providerOrderId,
                    "evt_test_" + unique
            );
        });
    }

    @Test
    void shouldCommitPaymentOrderAndWebhookEventTogether() {

        fixture = createFixture();

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                fixture.eventId(),
                "payment.captured",
                fixture.providerOrderId(),
                "pay_test_" + UUID.randomUUID(),
                20000L,
                "INR",
                PaymentStatus.CAPTURED
        );

        // Runs through the real Spring transactional proxy.
        processingService.processCapturedPayment(event);

        // Read actual committed MySQL rows.
        String paymentStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM payment_attempts
                WHERE attempt_id = ?
                """,
                String.class,
                fixture.attemptId()
        );

        String orderStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM orders
                WHERE id = ?
                """,
                String.class,
                fixture.orderId()
        );

        String webhookStatus = jdbc.queryForObject(
                """
                SELECT processing_status
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                String.class,
                "RAZORPAY",
                fixture.eventId()
        );

        assertEquals("CAPTURED", paymentStatus);
        assertEquals("PAID", orderStatus);
        assertEquals("PROCESSED", webhookStatus);
    }


    @Test
    void shouldRollbackPaymentAndOrderWhenWebhookInsertFails() {

        fixture = createFixture();

        // Insert an event with the same provider + event ID
        // to trigger the V14 MySQL unique constraint.
        jdbc.update("""
            INSERT INTO payment_webhook_events
                (provider, provider_event_id,
                 event_type, processing_status)
            VALUES (?, ?, ?, ?)
            """,
                "RAZORPAY",
                fixture.eventId(),
                "payment.captured",
                "PROCESSED"
        );

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                fixture.eventId(),
                "payment.captured",
                fixture.providerOrderId(),
                "pay_rollback_" + UUID.randomUUID(),
                20000L,
                "INR",
                PaymentStatus.CAPTURED
        );

        // The service modifies the managed PaymentAttempt and
        // Order, then attempts to insert a duplicate webhook event.
        // MySQL rejects the insert; Spring must roll back
        // the entire service transaction.
        assertThrows(
                DataIntegrityViolationException.class,
                () -> processingService.processCapturedPayment(event)
        );

        // Read fresh, committed database state.
        String paymentStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM payment_attempts
                WHERE attempt_id = ?
                """,
                String.class,
                fixture.attemptId()
        );

        String orderStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM orders
                WHERE id = ?
                """,
                String.class,
                fixture.orderId()
        );

        Integer eventCount = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                Integer.class,
                "RAZORPAY",
                fixture.eventId()
        );

        assertEquals("PENDING", paymentStatus);
        assertEquals("PAYMENT_PENDING", orderStatus);
        assertEquals(1, eventCount);

        // The original event must remain unchanged.
        String eventStatus = jdbc.queryForObject(
                """
                SELECT processing_status
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                String.class,
                "RAZORPAY",
                fixture.eventId()
        );

        assertEquals("PROCESSED", eventStatus);
    }


    @Test
    void shouldProcessConcurrentDuplicateWebhooksOnlyOnce()
            throws Exception {

        fixture = createFixture();

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                fixture.eventId(),
                "payment.captured",
                fixture.providerOrderId(),
                "pay_concurrent_" + UUID.randomUUID(),
                20000L,
                "INR",
                PaymentStatus.CAPTURED
        );

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Callable<ProcessingResult> task = () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Concurrent test start timed out"
                    );
                }
                return coordinator.processCapturedPayment(event);
            };

            Future<ProcessingResult> first =
                    executor.submit(task);

            Future<ProcessingResult> second =
                    executor.submit(task);

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            ProcessingResult result1 =
                    first.get(30, TimeUnit.SECONDS);

            ProcessingResult result2 =
                    second.get(30, TimeUnit.SECONDS);

            assertTrue(
                    (result1 == ProcessingResult.PROCESSED
                            && result2 == ProcessingResult.ALREADY_PROCESSED)
                            ||
                            (result2 == ProcessingResult.PROCESSED
                                    && result1 == ProcessingResult.ALREADY_PROCESSED)
            );

            Integer eventCount = jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM payment_webhook_events
                    WHERE provider = ?
                      AND provider_event_id = ?
                    """,
                    Integer.class,
                    "RAZORPAY",
                    fixture.eventId()
            );

            String paymentStatus = jdbc.queryForObject(
                    """
                    SELECT status
                    FROM payment_attempts
                    WHERE attempt_id = ?
                    """,
                    String.class,
                    fixture.attemptId()
            );

            String orderStatus = jdbc.queryForObject(
                    """
                    SELECT status
                    FROM orders
                    WHERE id = ?
                    """,
                    String.class,
                    fixture.orderId()
            );

            assertEquals(1, eventCount);
            assertEquals("CAPTURED", paymentStatus);
            assertEquals("PAID", orderStatus);

        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(
                    executor.awaitTermination(10, TimeUnit.SECONDS),
                    "Webhook test workers did not terminate"
            );
        }
    }


    @Test
    void shouldPersistFailedPaymentWithoutChangingOrderStatus() {

        fixture = createFixture();

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                fixture.eventId(),
                "payment.failed",
                fixture.providerOrderId(),
                "pay_failed_" + UUID.randomUUID(),
                20000L,
                "INR",
                PaymentStatus.FAILED
        );

        processingService.processFailedPayment(event);

        String attemptStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM payment_attempts
                WHERE attempt_id = ?
                """,
                String.class,
                fixture.attemptId()
        );

        String orderStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM orders
                WHERE id = ?
                """,
                String.class,
                fixture.orderId()
        );

        String webhookStatus = jdbc.queryForObject(
                """
                SELECT processing_status
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                String.class,
                "RAZORPAY",
                fixture.eventId()
        );

        String eventType = jdbc.queryForObject(
                """
                SELECT event_type
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                String.class,
                "RAZORPAY",
                fixture.eventId()
        );

        assertEquals("PENDING", attemptStatus);
        assertEquals("PAYMENT_PENDING", orderStatus);
        assertEquals("PROCESSED", webhookStatus);
        assertEquals("payment.failed", eventType);
    }

    @Test
    void shouldNotRevertPaidOrderWhenLateFailureArrives() {

        fixture = createFixture();

        VerifiedPaymentEvent capturedEvent = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                fixture.eventId(),
                "payment.captured",
                fixture.providerOrderId(),
                "pay_captured_" + UUID.randomUUID(),
                20000L,
                "INR",
                PaymentStatus.CAPTURED
        );

        processingService.processCapturedPayment(capturedEvent);

        VerifiedPaymentEvent lateFailedEvent = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                fixture.eventId() + "_late",
                "payment.failed",
                fixture.providerOrderId(),
                "pay_failed_" + UUID.randomUUID(),
                20000L,
                "INR",
                PaymentStatus.FAILED
        );

        processingService.processFailedPayment(lateFailedEvent);

        String attemptStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM payment_attempts
                WHERE attempt_id = ?
                """,
                String.class,
                fixture.attemptId()
        );

        String orderStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM orders
                WHERE id = ?
                """,
                String.class,
                fixture.orderId()
        );

        Integer processedEvents = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id IN (?, ?)
                  AND processing_status = 'PROCESSED'
                """,
                Integer.class,
                "RAZORPAY",
                fixture.eventId(),
                fixture.eventId() + "_late"
        );

        assertEquals("CAPTURED", attemptStatus);
        assertEquals("PAID", orderStatus);
        assertEquals(2, processedEvents);
    }

    @Test
    void shouldAcknowledgeDuplicateFailedPaymentOnlyOnce() {

        fixture = createFixture();

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                fixture.eventId(),
                "payment.failed",
                fixture.providerOrderId(),
                "pay_failed_" + UUID.randomUUID(),
                20000L,
                "INR",
                PaymentStatus.FAILED
        );

        ProcessingResult first = coordinator.processFailedPayment(event);
        ProcessingResult second = coordinator.processFailedPayment(event);

        assertEquals(ProcessingResult.PROCESSED, first);
        assertEquals(ProcessingResult.ALREADY_PROCESSED, second);

        Integer eventCount = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                Integer.class,
                "RAZORPAY",
                fixture.eventId()
        );

        String orderStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM orders
                WHERE id = ?
                """,
                String.class,
                fixture.orderId()
        );

        assertEquals(1, eventCount);
        assertEquals("PAYMENT_PENDING", orderStatus);
    }

    @Test
    void shouldRejectFailedPaymentAmountMismatchInMySql() {

        fixture = createFixture();

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                fixture.eventId(),
                "payment.failed",
                fixture.providerOrderId(),
                "pay_failed_" + UUID.randomUUID(),
                99999L,
                "INR",
                PaymentStatus.FAILED
        );

        assertThrows(
                IllegalStateException.class,
                () -> processingService.processFailedPayment(event)
        );

        Integer eventCount = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                Integer.class,
                "RAZORPAY",
                fixture.eventId()
        );

        String attemptStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM payment_attempts
                WHERE attempt_id = ?
                """,
                String.class,
                fixture.attemptId()
        );

        String orderStatus = jdbc.queryForObject(
                """
                SELECT status
                FROM orders
                WHERE id = ?
                """,
                String.class,
                fixture.orderId()
        );

        assertEquals(0, eventCount);
        assertEquals("PENDING", attemptStatus);
        assertEquals("PAYMENT_PENDING", orderStatus);
    }



    @Test
    void shouldHandleConcurrentCapturedAndFailedWebhooks()
            throws Exception {

        fixture = createFixture();

        String capturedEventId = fixture.eventId();
        String failedEventId = fixture.eventId() + "_race_failed";

        VerifiedPaymentEvent capturedEvent = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                capturedEventId,
                "payment.captured",
                fixture.providerOrderId(),
                "pay_captured_" + UUID.randomUUID(),
                20000L,
                "INR",
                PaymentStatus.CAPTURED
        );

        VerifiedPaymentEvent failedEvent = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                failedEventId,
                "payment.failed",
                fixture.providerOrderId(),
                "pay_failed_" + UUID.randomUUID(),
                20000L,
                "INR",
                PaymentStatus.FAILED
        );

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {

            Callable<ProcessingResult> captureTask = () -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Capture task start timed out"
                    );
                }

                return coordinator.processCapturedPayment(
                        capturedEvent
                );
            };

            Callable<ProcessingResult> failedTask = () -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Failed task start timed out"
                    );
                }

                return coordinator.processFailedPayment(
                        failedEvent
                );
            };

            Future<ProcessingResult> captureFuture =
                    executor.submit(captureTask);

            Future<ProcessingResult> failedFuture =
                    executor.submit(failedTask);

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS),
                    "Workers were not ready"
            );

            start.countDown();

            ProcessingResult capturedResult =
                    captureFuture.get(30, TimeUnit.SECONDS);

            ProcessingResult failedResult =
                    failedFuture.get(30, TimeUnit.SECONDS);

            assertEquals(
                    ProcessingResult.PROCESSED,
                    capturedResult
            );

            assertEquals(
                    ProcessingResult.PROCESSED,
                    failedResult
            );

            // Verify actual committed MySQL state.

            String attemptStatus = jdbc.queryForObject(
                    """
                    SELECT status
                    FROM payment_attempts
                    WHERE attempt_id = ?
                    """,
                    String.class,
                    fixture.attemptId()
            );

            String orderStatus = jdbc.queryForObject(
                    """
                    SELECT status
                    FROM orders
                    WHERE id = ?
                    """,
                    String.class,
                    fixture.orderId()
            );

            Integer processedEvents = jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM payment_webhook_events
                    WHERE provider = ?
                      AND provider_event_id IN (?, ?)
                      AND processing_status = 'PROCESSED'
                    """,
                    Integer.class,
                    "RAZORPAY",
                    capturedEventId,
                    failedEventId
            );

            Integer capturedCount = jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM payment_webhook_events
                    WHERE provider = ?
                      AND provider_event_id = ?
                      AND event_type = 'payment.captured'
                    """,
                    Integer.class,
                    "RAZORPAY",
                    capturedEventId
            );

            Integer failedCount = jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM payment_webhook_events
                    WHERE provider = ?
                      AND provider_event_id = ?
                      AND event_type = 'payment.failed'
                    """,
                    Integer.class,
                    "RAZORPAY",
                    failedEventId
            );

            String providerPaymentId = jdbc.queryForObject(
                    """
                    SELECT provider_payment_id
                    FROM payment_attempts
                    WHERE attempt_id = ?
                    """,
                    String.class,
                    fixture.attemptId()
            );

            // Captured payment must determine final order state.
            assertEquals("CAPTURED", attemptStatus);
            assertEquals("PAID", orderStatus);

            // Both distinct webhook events must be recorded.
            assertEquals(2, processedEvents);
            assertEquals(1, capturedCount);
            assertEquals(1, failedCount);

            // The captured payment ID must be retained.
            assertEquals(
                    capturedEvent.providerPaymentId(),
                    providerPaymentId
            );

        } finally {

            start.countDown();

            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            10,
                            TimeUnit.SECONDS
                    ),
                    "Webhook test workers did not terminate"
            );
        }
    }



    @AfterEach
    void cleanup() {

        if (fixture == null) {
            return;
        }

        transactionTemplate.executeWithoutResult(status -> {

            jdbc.update(
                    """
                    DELETE FROM payment_webhook_events
                    WHERE provider = ?
                      AND provider_event_id IN (?, ?, ?)
                    """,
                    "RAZORPAY",
                    fixture.eventId(),
                    fixture.eventId() + "_late",
                    fixture.eventId() + "_race_failed"
            );

            attemptRepository
                    .findByAttemptId(fixture.attemptId())
                    .ifPresent(attemptRepository::delete);

            attemptRepository.flush();

            orderRepository.findById(fixture.orderId())
                    .ifPresent(orderRepository::delete);

            orderRepository.flush();

            productRepository.delete(fixture.product());
            customerRepository.delete(fixture.customer());
        });



    }
}
