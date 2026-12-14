
package com.ecommerce.service;

import com.ecommerce.model.*;
import com.ecommerce.payment.integration.*;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundGateway;
import com.ecommerce.repository.*;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.ecommerce.payment.integration.razorpay.RazorpayRefundWebhookParser;
import java.util.ArrayList;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class PaymentRefundMySqlIntegrationTest {

    private static final long CAPTURED_MINOR = 79900L;

    @Autowired
    private PaymentRefundService refundService;

    @Autowired
    private PaymentWebhookProcessingService processingService;

    @Autowired
    private SpringDataPaymentRefundRepository refundRepository;

    @Autowired
    private SpringDataPaymentAttemptRepository attemptRepository;

    @Autowired
    private SpringDataOrderRepository orderRepository;

    @Autowired
    private SpringDataCustomerRepository customerRepository;

    @Autowired
    private SpringDataProductRepository productRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private PaymentRefundSubmissionService submissionService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentRefundRecoveryAssociationService recoveryAssociationService;

    @Autowired
    private PaymentRefundResultService refundResultService;


    @Autowired
    private RazorpayRefundWebhookCoordinator refundWebhookCoordinator;

    @Autowired
    private PaymentRefundAccountingService accountingService;


    @Autowired
    private RootRefundCreationService rootRefundCreationService;

    /*
     * Replace only the external Razorpay gateway.
     *
     * All JPA repositories and refund services remain real.
     * No network requests will be sent to Razorpay.
     */
    @MockitoBean
    private RazorpayRefundGateway refundGateway;


    /*
     * Track the refund webhook event IDs created by
     * each test so they can be cleaned up afterward.
     */
    private final List<String> refundWebhookEventIds =
            new ArrayList<>();


    private TestFixture fixture;

    private record TestFixture(
            Product product,
            Customer customer,
            long orderId,
            long paymentAttemptId,
            String eventId
    ) {}

    /*
     * =====================================================
     * FIXTURE: CREATE A REAL CAPTURED PAYMENT
     * =====================================================
     */
    private TestFixture createFixture() {

        String unique = UUID.randomUUID().toString();

        TestFixture created = transactionTemplate.execute(status -> {

            long customerId = ThreadLocalRandom.current()
                    .nextLong(
                            5_000_000_000L,
                            6_000_000_000L
                    );

            long orderId = ThreadLocalRandom.current()
                    .nextLong(
                            6_000_000_000L,
                            7_000_000_000L
                    );

            Product product = productRepository.saveAndFlush(
                    new Product(
                            "Refund Test Product",
                            "Electronics",
                            new BigDecimal("799.00"),
                            "Refund integration test",
                            "TestBrand"
                    )
            );

            Customer customer = customerRepository.saveAndFlush(
                    new Customer(
                            customerId,
                            "Refund Test Customer",
                            "refund-" + unique + "@example.com"
                    )
            );

            Order order = new Order.Builder()
                    .id(orderId)
                    .customer(customer)
                    .items(List.of(new OrderItem(product, 1)))
                    .paymentType(PaymentType.values()[0])
                    .build();

            order.updateStatus(OrderStatus.PAYMENT_PENDING);

            orderRepository.saveAndFlush(order);

            PaymentAttempt attempt = new PaymentAttempt(
                    order,
                    PaymentProvider.RAZORPAY,
                    CAPTURED_MINOR,
                    "INR"
            );

            assertTrue(attempt.claimCheckoutCreation());

            attempt.completeCheckoutCreation(
                    "order_refund_" + unique
            );

            attemptRepository.saveAndFlush(attempt);

            return new TestFixture(
                    product,
                    customer,
                    orderId,
                    attempt.getId(),
                    "evt_refund_" + unique
            );
        });

        /*
         * Use the real webhook processing service.
         * The transaction updates:
         *
         * PaymentAttempt -> CAPTURED
         * Order          -> PAID
         */
        PaymentAttempt attempt = attemptRepository
                .findById(created.paymentAttemptId())
                .orElseThrow();

        VerifiedPaymentEvent event = new VerifiedPaymentEvent(
                PaymentProvider.RAZORPAY,
                created.eventId(),
                "payment.captured",
                attempt.getProviderOrderId(),
                "pay_refund_" + unique,
                CAPTURED_MINOR,
                "INR",
                PaymentStatus.CAPTURED
        );

        processingService.processCapturedPayment(event);

        assertEquals(
                "CAPTURED",
                paymentStatus(created.paymentAttemptId())
        );

        assertEquals(
                "PAID",
                orderStatus(created.orderId())
        );

        return created;
    }

    private String paymentStatus(long attemptId) {
        return jdbc.queryForObject(
                """
                SELECT status
                FROM payment_attempts
                WHERE id = ?
                """,
                String.class,
                attemptId
        );
    }

    private String orderStatus(long orderId) {
        return jdbc.queryForObject(
                """
                SELECT status
                FROM orders
                WHERE id = ?
                """,
                String.class,
                orderId
        );
    }

    private int refundCount() {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM payment_refunds
                WHERE payment_attempt_id = ?
                """,
                Integer.class,
                fixture.paymentAttemptId()
        );

        return count == null ? 0 : count;
    }



    private String createUnknownRefund(long amountMinor) {

        var reservation = refundService.reserveRefund(
                fixture.orderId(),
                amountMinor,
                "refund-recovery-" + UUID.randomUUID()
        );

        String refundId = reservation.refundId();

        var claim = submissionService.claimSubmission(refundId);

        assertTrue(claim.newlyClaimed());

        assertEquals(
                RefundStatus.SUBMITTING,
                claim.status()
        );

        var uncertain =
                refundResultService.recordUncertainOutcome(refundId);

        assertEquals(
                RefundStatus.UNKNOWN,
                uncertain.status()
        );

        return refundId;
    }


    private RazorpayRefundWebhookParser.ParsedRefundEvent
    refundWebhookEvent(
            String eventType,
            VerifiedRefundSnapshot snapshot
    ) {

        String eventId = "evt_refund_webhook_"
                + UUID.randomUUID().toString().replace("-", "");

        refundWebhookEventIds.add(eventId);

        return new RazorpayRefundWebhookParser.ParsedRefundEvent(
                eventId,
                eventType,
                snapshot
        );
    }

    private int webhookEventCount(String eventId) {

        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                Integer.class,
                "RAZORPAY",
                eventId
        );

        return count == null ? 0 : count;
    }

    private String webhookStatus(String eventId) {

        return jdbc.queryForObject(
                """
                SELECT processing_status
                FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                String.class,
                "RAZORPAY",
                eventId
        );
    }


    private VerifiedRefundSnapshot recoveredSnapshot(
            String localRefundId,
            String providerRefundId,
            long amountMinor
    ) {
        String providerPaymentId = attemptRepository
                .findById(fixture.paymentAttemptId())
                .orElseThrow()
                .getProviderPaymentId();

        return new VerifiedRefundSnapshot(
                providerRefundId,
                providerPaymentId,
                RefundStatus.SUCCEEDED,
                amountMinor,
                "INR",
                localRefundId
        );
    }

    private String refundStatus(String refundId) {
        return jdbc.queryForObject(
                """
                SELECT status
                FROM payment_refunds
                WHERE refund_id = ?
                """,
                String.class,
                refundId
        );
    }


    /*
     * =====================================================
     * TEST 1: CONCURRENT REFUNDS CANNOT EXCEED CAPTURE
     * =====================================================
     */
    @Test
    void shouldPreventConcurrentOverRefunding()
            throws Exception {

        fixture = createFixture();

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Callable<Boolean> task = () -> {

                String key =
                        "refund-race-" + UUID.randomUUID();

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Refund worker start timed out"
                    );
                }

                try {
                    refundService.reserveRefund(
                            fixture.orderId(),
                            50000L,
                            key
                    );

                    return true;

                } catch (IllegalStateException ex) {
                    assertTrue(
                            ex.getMessage().contains(
                                    "remaining refundable amount"
                            )
                    );

                    return false;
                }
            };

            Future<Boolean> first = executor.submit(task);
            Future<Boolean> second = executor.submit(task);

            assertTrue(ready.await(10, TimeUnit.SECONDS));

            start.countDown();

            boolean result1 = first.get(
                    30,
                    TimeUnit.SECONDS
            );

            boolean result2 = second.get(
                    30,
                    TimeUnit.SECONDS
            );

            // Exactly one reservation succeeds.
            assertNotEquals(result1, result2);

            assertEquals(1, refundCount());

            Long reserved = jdbc.queryForObject(
                    """
                    SELECT SUM(amount_minor)
                    FROM payment_refunds
                    WHERE payment_attempt_id = ?
                    """,
                    Long.class,
                    fixture.paymentAttemptId()
            );

            assertEquals(50000L, reserved);

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            10,
                            TimeUnit.SECONDS
                    )
            );
        }
    }

    /*
     * =====================================================
     * TEST 2: CONCURRENT RETRIES USE ONE REFUND
     * =====================================================
     */
    @Test
    void shouldReserveOnceForConcurrentIdempotentRetries()
            throws Exception {

        fixture = createFixture();

        String key = "refund-same-" + UUID.randomUUID();

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Callable<PaymentRefundService.RefundReservationResult>
                    task = () -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Refund retry start timed out"
                    );
                }

                return refundService.reserveRefund(
                        fixture.orderId(),
                        29900L,
                        key
                );
            };

            var first = executor.submit(task);
            var second = executor.submit(task);

            assertTrue(ready.await(10, TimeUnit.SECONDS));

            start.countDown();

            var result1 = first.get(
                    30,
                    TimeUnit.SECONDS
            );

            var result2 = second.get(
                    30,
                    TimeUnit.SECONDS
            );

            assertEquals(
                    result1.refundId(),
                    result2.refundId()
            );

            assertNotEquals(
                    result1.newlyReserved(),
                    result2.newlyReserved()
            );

            assertEquals(1, refundCount());

            assertEquals(
                    "RESERVED",
                    jdbc.queryForObject(
                            """
                            SELECT status
                            FROM payment_refunds
                            WHERE idempotency_key = ?
                            """,
                            String.class,
                            key
                    )
            );

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            10,
                            TimeUnit.SECONDS
                    )
            );
        }
    }

    /*
     * =====================================================
     * TEST 3: UNKNOWN REFUND STILL RESERVES BALANCE
     * =====================================================
     */
    @Test
    void shouldBlockOverRefundingWhenPreviousOutcomeUnknown() {

        fixture = createFixture();

        String firstKey =
                "refund-unknown-" + UUID.randomUUID();

        var first = refundService.reserveRefund(
                fixture.orderId(),
                50000L,
                firstKey
        );

        assertTrue(first.newlyReserved());

        /*
         * Simulate an uncertain provider response.
         * Transition methods will be added in the
         * refund processing phase.
         */
        assertEquals(
                1,
                jdbc.update(
                        """
                        UPDATE payment_refunds
                        SET status = 'UNKNOWN'
                        WHERE refund_id = ?
                        """,
                        first.refundId()
                )
        );

        assertThrows(
                IllegalStateException.class,
                () -> refundService.reserveRefund(
                        fixture.orderId(),
                        40000L,
                        "refund-over-limit-" + UUID.randomUUID()
                )
        );

        assertEquals(1, refundCount());

        assertEquals(
                "UNKNOWN",
                jdbc.queryForObject(
                        """
                        SELECT status
                        FROM payment_refunds
                        WHERE refund_id = ?
                        """,
                        String.class,
                        first.refundId()
                )
        );
    }

    /*
     * =====================================================
     * TEST 4: TRANSACTION ROLLBACK
     * =====================================================
     */
    @Test
    void shouldRollbackRefundReservationWhenTransactionFails() {

        fixture = createFixture();

        String key =
                "refund-rollback-" + UUID.randomUUID();

        assertThrows(
                IllegalStateException.class,
                () -> transactionTemplate.execute(status -> {

                    refundService.reserveRefund(
                            fixture.orderId(),
                            29900L,
                            key
                    );

                    /*
                     * Simulate a later failure inside the
                     * same transaction.
                     *
                     * The refund insert must roll back.
                     */
                    throw new IllegalStateException(
                            "Simulated transaction failure"
                    );
                })
        );

        assertEquals(0, refundCount());

        assertTrue(
                refundRepository
                        .findByIdempotencyKey(key)
                        .isEmpty()
        );

        // Captured payment and paid order stay intact.
        assertEquals(
                "CAPTURED",
                paymentStatus(fixture.paymentAttemptId())
        );

        assertEquals(
                "PAID",
                orderStatus(fixture.orderId())
        );
    }




    @Test
    void shouldAllowOnlyOneConcurrentRefundSubmissionClaim()
            throws Exception {

        fixture = createFixture();

        var reservation = refundService.reserveRefund(
                fixture.orderId(),
                29900L,
                "refund-claim-" + UUID.randomUUID()
        );

        String refundId = reservation.refundId();

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Callable<PaymentRefundSubmissionService.RefundSubmissionClaim>
                    task = () -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Refund claim worker timed out"
                    );
                }

                return submissionService.claimSubmission(
                        refundId
                );
            };

            var first = executor.submit(task);
            var second = executor.submit(task);

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS)
            );

            start.countDown();

            var result1 = first.get(
                    30,
                    TimeUnit.SECONDS
            );

            var result2 = second.get(
                    30,
                    TimeUnit.SECONDS
            );

            // Exactly one worker acquires the claim.
            assertNotEquals(
                    result1.newlyClaimed(),
                    result2.newlyClaimed()
            );

            assertEquals(
                    RefundStatus.SUBMITTING,
                    result1.status()
            );

            assertEquals(
                    RefundStatus.SUBMITTING,
                    result2.status()
            );

            String storedStatus = jdbc.queryForObject(
                    """
                    SELECT status
                    FROM payment_refunds
                    WHERE refund_id = ?
                    """,
                    String.class,
                    refundId
            );

            assertEquals(
                    "SUBMITTING",
                    storedStatus
            );

            // Both workers still refer to one refund.
            assertEquals(1, refundCount());

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            10,
                            TimeUnit.SECONDS
                    )
            );
        }
    }



    @Test
    void shouldRollbackSubmissionClaimWhenTransactionFails() {

        fixture = createFixture();

        var reservation = refundService.reserveRefund(
                fixture.orderId(),
                29900L,
                "refund-claim-rollback-" + UUID.randomUUID()
        );

        String refundId = reservation.refundId();

        assertEquals(
                "RESERVED",
                jdbc.queryForObject(
                        """
                        SELECT status
                        FROM payment_refunds
                        WHERE refund_id = ?
                        """,
                        String.class,
                        refundId
                )
        );

        /*
         * The submission claim joins the existing transaction.
         * An exception rolls the whole transaction back.
         */
        assertThrows(
                IllegalStateException.class,
                () -> transactionTemplate.executeWithoutResult(
                        status -> {

                            var claim =
                                    submissionService.claimSubmission(
                                            refundId
                                    );

                            assertTrue(claim.newlyClaimed());

                            throw new IllegalStateException(
                                    "Simulated transaction failure"
                            );
                        }
                )
        );

        // The SUBMITTING update must not persist.
        assertEquals(
                "RESERVED",
                jdbc.queryForObject(
                        """
                        SELECT status
                        FROM payment_refunds
                        WHERE refund_id = ?
                        """,
                        String.class,
                        refundId
                )
        );

        // A later valid worker can still claim it.
        var retry = submissionService.claimSubmission(
                refundId
        );

        assertTrue(retry.newlyClaimed());

        assertEquals(
                RefundStatus.SUBMITTING,
                retry.status()
        );

        assertEquals(1, refundCount());
    }



    /*
     * =====================================================
     * TEST CLEANUP
     * =====================================================
     */
    @AfterEach
    void cleanup() {

        if (fixture == null) {
            return;
        }

        transactionTemplate.executeWithoutResult(status -> {

            // Refunds reference payment attempts.
            refundRepository.deleteAll(
                    refundRepository
                            .findByPaymentAttempt_IdOrderByIdAsc(
                                    fixture.paymentAttemptId()
                            )
            );

            refundRepository.flush();


            /*
             * Delete refund webhook events created by this test.
             *
             * Keep this before deleting payment attempts,
             * orders, products, and customers.
             */
            for (String refundEventId : refundWebhookEventIds) {

                jdbc.update(
                        """
                        DELETE FROM payment_webhook_events
                        WHERE provider = ?
                          AND provider_event_id = ?
                        """,
                        "RAZORPAY",
                        refundEventId
                );
            }

            refundWebhookEventIds.clear();


            jdbc.update(
                    """
                    DELETE FROM payment_webhook_events
                    WHERE provider = ?
                      AND provider_event_id = ?
                    """,
                    "RAZORPAY",
                    fixture.eventId()
            );

            attemptRepository.deleteById(
                    fixture.paymentAttemptId()
            );

            attemptRepository.flush();

            orderRepository.deleteById(
                    fixture.orderId()
            );

            orderRepository.flush();

            productRepository.delete(
                    fixture.product()
            );

            customerRepository.delete(
                    fixture.customer()
            );
        });
    }


    @Test
    void shouldRecoverUnknownRefundInMySql() {

        fixture = createFixture();

        String refundId = createUnknownRefund(29900L);

        String providerRefundId =
                "rfnd_recovery_" + UUID.randomUUID()
                        .toString().replace("-", "");

        var snapshot = recoveredSnapshot(
                refundId,
                providerRefundId,
                29900L
        );

        var result = recoveryAssociationService
                .associateRecoveredRefund(refundId, snapshot);

        assertEquals(RefundStatus.SUCCEEDED, result.status());

        assertEquals(
                "SUCCEEDED",
                refundStatus(refundId)
        );

        assertEquals(
                providerRefundId,
                jdbc.queryForObject(
                        """
                        SELECT provider_refund_id
                        FROM payment_refunds
                        WHERE refund_id = ?
                        """,
                        String.class,
                        refundId
                )
        );

        assertEquals(1, refundCount());
    }


    @Test
    void shouldPreventConcurrentRecoveryOfSameProviderRefund()
            throws Exception {

        fixture = createFixture();

        String firstRefundId = createUnknownRefund(29900L);
        String secondRefundId = createUnknownRefund(29900L);

        String providerRefundId =
                "rfnd_race_" + UUID.randomUUID()
                        .toString().replace("-", "");

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {

            Callable<Boolean> firstTask = () -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "First recovery worker timed out"
                    );
                }

                try {
                    recoveryAssociationService.associateRecoveredRefund(
                            firstRefundId,
                            recoveredSnapshot(
                                    firstRefundId,
                                    providerRefundId,
                                    29900L
                            )
                    );
                    return true;
                } catch (RuntimeException ex) {
                    return false;
                }
            };

            Callable<Boolean> secondTask = () -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Second recovery worker timed out"
                    );
                }

                try {
                    recoveryAssociationService.associateRecoveredRefund(
                            secondRefundId,
                            recoveredSnapshot(
                                    secondRefundId,
                                    providerRefundId,
                                    29900L
                            )
                    );
                    return true;
                } catch (RuntimeException ex) {
                    return false;
                }
            };

            Future<Boolean> first = executor.submit(firstTask);
            Future<Boolean> second = executor.submit(secondTask);

            assertTrue(ready.await(10, TimeUnit.SECONDS));

            start.countDown();

            boolean firstSucceeded =
                    first.get(30, TimeUnit.SECONDS);

            boolean secondSucceeded =
                    second.get(30, TimeUnit.SECONDS);

            // Exactly one database transaction may succeed.
            assertNotEquals(
                    firstSucceeded,
                    secondSucceeded
            );

            Integer linkedCount = jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM payment_refunds
                    WHERE provider_refund_id = ?
                    """,
                    Integer.class,
                    providerRefundId
            );

            assertEquals(1, linkedCount);

            assertEquals(2, refundCount());

            assertEquals(
                    1L,
                    List.of(
                                    refundStatus(firstRefundId),
                                    refundStatus(secondRefundId)
                            ).stream()
                            .filter("SUCCEEDED"::equals)
                            .count()
            );

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            10,
                            TimeUnit.SECONDS
                    )
            );
        }
    }


    @Test
    void shouldRollbackRecoveredRefundAssociation() {

        fixture = createFixture();

        String refundId = createUnknownRefund(29900L);

        String providerRefundId =
                "rfnd_rollback_" + UUID.randomUUID()
                        .toString().replace("-", "");

        var snapshot = recoveredSnapshot(
                refundId,
                providerRefundId,
                29900L
        );

        assertThrows(
                IllegalStateException.class,
                () -> transactionTemplate.executeWithoutResult(
                        status -> {

                            var result =
                                    recoveryAssociationService
                                            .associateRecoveredRefund(
                                                    refundId,
                                                    snapshot
                                            );

                            assertEquals(
                                    RefundStatus.SUCCEEDED,
                                    result.status()
                            );

                            throw new IllegalStateException(
                                    "Simulated application failure"
                            );
                        }
                )
        );

        assertEquals(
                "UNKNOWN",
                refundStatus(refundId)
        );

        String savedProviderRefundId =
                jdbc.queryForObject(
                        """
                        SELECT provider_refund_id
                        FROM payment_refunds
                        WHERE refund_id = ?
                        """,
                        String.class,
                        refundId
                );

        assertNull(savedProviderRefundId);

        assertEquals(1, refundCount());
    }



    @Test
    void shouldRecoverSameRefundIdempotently() {

        fixture = createFixture();

        String refundId = createUnknownRefund(29900L);

        String providerRefundId =
                "rfnd_repeat_" + UUID.randomUUID()
                        .toString().replace("-", "");

        var snapshot = recoveredSnapshot(
                refundId,
                providerRefundId,
                29900L
        );

        var first = recoveryAssociationService
                .associateRecoveredRefund(refundId, snapshot);

        var second = recoveryAssociationService
                .associateRecoveredRefund(refundId, snapshot);

        assertEquals(
                RefundStatus.SUCCEEDED,
                first.status()
        );

        assertEquals(
                RefundStatus.SUCCEEDED,
                second.status()
        );

        assertFalse(second.changed());

        assertEquals(
                "SUCCEEDED",
                refundStatus(refundId)
        );

        assertEquals(1, refundCount());

        Integer linkedCount = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM payment_refunds
                WHERE provider_refund_id = ?
                """,
                Integer.class,
                providerRefundId
        );

        assertEquals(1, linkedCount);
    }


    /*
     * =====================================================
     * REFUND WEBHOOK INTEGRATION TEST 1
     * A successful outcome commits the refund and event.
     * =====================================================
     */
    @Test
    void shouldProcessRefundWebhookAtomicallyInMySql() {

        fixture = createFixture();

        String refundId = createUnknownRefund(29900L);

        String providerRefundId =
                "rfnd_webhook_" +
                        UUID.randomUUID().toString().replace("-", "");

        VerifiedRefundSnapshot snapshot = recoveredSnapshot(
                refundId,
                providerRefundId,
                29900L
        );

        var event = refundWebhookEvent(
                "refund.processed",
                snapshot
        );

        var result =
                refundWebhookCoordinator.processRefundOutcome(event);

        assertEquals(
                RazorpayRefundWebhookCoordinator.ProcessingResult.PROCESSED,
                result
        );

        assertEquals("SUCCEEDED", refundStatus(refundId));

        assertEquals("PROCESSED", webhookStatus(event.eventId()));

        assertEquals(
                providerRefundId,
                jdbc.queryForObject(
                        """
                        SELECT provider_refund_id
                        FROM payment_refunds
                        WHERE refund_id = ?
                        """,
                        String.class,
                        refundId
                )
        );

        assertEquals(1, webhookEventCount(event.eventId()));
    }

    /*
     * =====================================================
     * REFUND WEBHOOK INTEGRATION TEST 2
     * Duplicate delivery is idempotent.
     * =====================================================
     */
    @Test
    void shouldDeduplicateRefundWebhookInMySql() {

        fixture = createFixture();

        String refundId = createUnknownRefund(29900L);

        String providerRefundId =
                "rfnd_duplicate_" +
                        UUID.randomUUID().toString().replace("-", "");

        var event = refundWebhookEvent(
                "refund.processed",
                recoveredSnapshot(
                        refundId,
                        providerRefundId,
                        29900L
                )
        );

        var first =
                refundWebhookCoordinator.processRefundOutcome(event);

        var second =
                refundWebhookCoordinator.processRefundOutcome(event);

        assertEquals(
                RazorpayRefundWebhookCoordinator.ProcessingResult.PROCESSED,
                first
        );

        assertEquals(
                RazorpayRefundWebhookCoordinator.ProcessingResult.ALREADY_PROCESSED,
                second
        );

        assertEquals("SUCCEEDED", refundStatus(refundId));

        assertEquals("PROCESSED", webhookStatus(event.eventId()));

        assertEquals(1, webhookEventCount(event.eventId()));

        assertEquals(1, refundCount());
    }

    /*
     * =====================================================
     * REFUND WEBHOOK INTEGRATION TEST 3
     * A payment-ID mismatch rolls back the event insert.
     * =====================================================
     */
    @Test
    void shouldRollbackRefundWebhookOnPaymentMismatch() {

        fixture = createFixture();

        String refundId = createUnknownRefund(29900L);

        String providerRefundId =
                "rfnd_mismatch_" +
                        UUID.randomUUID().toString().replace("-", "");

        VerifiedRefundSnapshot invalidSnapshot =
                new VerifiedRefundSnapshot(
                        providerRefundId,
                        "pay_wrong_" +
                                UUID.randomUUID()
                                        .toString()
                                        .replace("-", ""),
                        RefundStatus.SUCCEEDED,
                        29900L,
                        "INR",
                        refundId
                );

        var event = refundWebhookEvent(
                "refund.processed",
                invalidSnapshot
        );

        assertThrows(
                IllegalStateException.class,
                () -> refundWebhookCoordinator.processRefundOutcome(event)
        );

        /*
         * Neither the local refund nor the webhook event
         * should be committed.
         */
        assertEquals("UNKNOWN", refundStatus(refundId));

        assertEquals(0, webhookEventCount(event.eventId()));

        assertNull(
                jdbc.queryForObject(
                        """
                        SELECT provider_refund_id
                        FROM payment_refunds
                        WHERE refund_id = ?
                        """,
                        String.class,
                        refundId
                )
        );
    }

    /*
     * =====================================================
     * REFUND WEBHOOK INTEGRATION TEST 4
     * A conflicting later event cannot reverse success.
     * =====================================================
     */
    @Test
    void shouldRejectConflictingTerminalRefundWebhookInMySql() {

        fixture = createFixture();

        String refundId = createUnknownRefund(29900L);

        String providerRefundId =
                "rfnd_terminal_" +
                        UUID.randomUUID().toString().replace("-", "");

        VerifiedRefundSnapshot successSnapshot = recoveredSnapshot(
                refundId,
                providerRefundId,
                29900L
        );

        var successfulEvent = refundWebhookEvent(
                "refund.processed",
                successSnapshot
        );

        refundWebhookCoordinator.processRefundOutcome(
                successfulEvent
        );

        assertEquals("SUCCEEDED", refundStatus(refundId));

        /*
         * Simulate a conflicting FAILED notification
         * for the same provider refund but with
         * a different webhook event ID.
         */
        VerifiedRefundSnapshot failedSnapshot =
                new VerifiedRefundSnapshot(
                        providerRefundId,
                        successSnapshot.providerPaymentId(),
                        RefundStatus.FAILED,
                        29900L,
                        "INR",
                        refundId
                );

        var conflictingEvent = refundWebhookEvent(
                "refund.failed",
                failedSnapshot
        );

        assertThrows(
                IllegalStateException.class,
                () -> refundWebhookCoordinator.processRefundOutcome(
                        conflictingEvent
                )
        );

        /*
         * The committed successful result must remain
         * unchanged; the conflicting event rolls back.
         */
        assertEquals("SUCCEEDED", refundStatus(refundId));

        assertEquals(
                "PROCESSED",
                webhookStatus(successfulEvent.eventId())
        );

        assertEquals(
                1,
                webhookEventCount(successfulEvent.eventId())
        );

        assertEquals(
                0,
                webhookEventCount(conflictingEvent.eventId())
        );
    }



    /*
     * TEST 1 — No refunds.
     */
    @Test
    void shouldShowFullAvailableBalanceBeforeRefunds() {

        fixture = createFixture();

        var summary = accountingService.calculate(
                fixture.paymentAttemptId()
        );

        assertEquals(79900L, summary.capturedMinor());
        assertEquals(0L, summary.succeededMinor());
        assertEquals(0L, summary.inFlightMinor());
        assertEquals(79900L, summary.availableMinor());

        assertEquals(
                PaymentRefundAccountingService.RefundCoverage.NONE,
                summary.coverage()
        );
    }

    /*
     * TEST 2 — UNKNOWN refund reserves balance.
     */
    @Test
    void shouldIncludeUnknownRefundInMySqlAccounting() {

        fixture = createFixture();

        String refundId = createUnknownRefund(29900L);

        var summary = accountingService.calculate(
                fixture.paymentAttemptId()
        );

        assertEquals("UNKNOWN", refundStatus(refundId));

        assertEquals(0L, summary.succeededMinor());
        assertEquals(29900L, summary.inFlightMinor());
        assertEquals(50000L, summary.availableMinor());

        assertEquals(
                PaymentRefundAccountingService.RefundCoverage.NONE,
                summary.coverage()
        );
    }

    /*
     * TEST 3 — Successful refunds advance from
     * PARTIAL to FULL coverage.
     */
    @Test
    void shouldTrackPartialAndFullRefundsInMySql() {

        fixture = createFixture();

        String firstRefundId = createUnknownRefund(29900L);

        String firstProviderRefundId =
                "rfnd_accounting_first_" +
                        UUID.randomUUID().toString().replace("-", "");

        recoveryAssociationService.associateRecoveredRefund(
                firstRefundId,
                recoveredSnapshot(
                        firstRefundId,
                        firstProviderRefundId,
                        29900L
                )
        );

        var partial = accountingService.calculate(
                fixture.paymentAttemptId()
        );

        assertEquals(29900L, partial.succeededMinor());
        assertEquals(0L, partial.inFlightMinor());
        assertEquals(50000L, partial.availableMinor());

        assertEquals(
                PaymentRefundAccountingService.RefundCoverage.PARTIAL,
                partial.coverage()
        );

        String secondRefundId = createUnknownRefund(50000L);

        String secondProviderRefundId =
                "rfnd_accounting_second_" +
                        UUID.randomUUID().toString().replace("-", "");

        recoveryAssociationService.associateRecoveredRefund(
                secondRefundId,
                recoveredSnapshot(
                        secondRefundId,
                        secondProviderRefundId,
                        50000L
                )
        );

        var full = accountingService.calculate(
                fixture.paymentAttemptId()
        );

        assertEquals(79900L, full.succeededMinor());
        assertEquals(0L, full.inFlightMinor());
        assertEquals(0L, full.availableMinor());

        assertEquals(
                PaymentRefundAccountingService.RefundCoverage.FULL,
                full.coverage()
        );

        // Capture remains an immutable payment-history fact.
        assertEquals(
                "CAPTURED",
                paymentStatus(fixture.paymentAttemptId())
        );
    }

    /*
     * TEST 4 — A definitive FAILED refund
     * releases its previously reserved balance.
     */
    @Test
    void shouldReleaseFailedRefundBalanceInMySql() {

        fixture = createFixture();

        String refundId = createUnknownRefund(29900L);

        String providerRefundId =
                "rfnd_accounting_failed_" +
                        UUID.randomUUID().toString().replace("-", "");

        String providerPaymentId = attemptRepository
                .findById(fixture.paymentAttemptId())
                .orElseThrow()
                .getProviderPaymentId();

        var failedSnapshot = new VerifiedRefundSnapshot(
                providerRefundId,
                providerPaymentId,
                RefundStatus.FAILED,
                29900L,
                "INR",
                refundId
        );

        recoveryAssociationService.associateRecoveredRefund(
                refundId,
                failedSnapshot
        );

        assertEquals("FAILED", refundStatus(refundId));

        var summary = accountingService.calculate(
                fixture.paymentAttemptId()
        );

        assertEquals(0L, summary.succeededMinor());
        assertEquals(0L, summary.inFlightMinor());
        assertEquals(79900L, summary.availableMinor());

        assertEquals(
                PaymentRefundAccountingService.RefundCoverage.NONE,
                summary.coverage()
        );
    }


    /*
     * =====================================================
     * TEST 1 — Verify committed submission claim
     * before gateway invocation.
     * =====================================================
     */
    @Test
    void shouldCommitRefundClaimBeforeCallingGateway() {

        fixture = createFixture();

        String key = "refund-gateway-" + UUID.randomUUID();

        String providerRefundId =
                "rfnd_gateway_" +
                        UUID.randomUUID().toString().replace("-", "");

        when(refundGateway.submitRefund(any(RefundCommand.class)))
                .thenAnswer(invocation -> {

                    RefundCommand command =
                            invocation.getArgument(0);

                    /*
                     * This query executes when the gateway
                     * mock is invoked.
                     *
                     * The SUBMITTING claim must already
                     * be committed to MySQL.
                     */
                    String storedStatus = refundStatus(
                            command.refundId()
                    );

                    assertEquals(
                            "SUBMITTING",
                            storedStatus
                    );

                    assertEquals(29900L, command.amountMinor());
                    assertEquals("INR", command.currency());
                    assertEquals(
                            "refund_" + command.refundId().replace("-", ""),
                            command.idempotencyKey()
                    );

                    assertTrue(
                            command.providerPaymentId().startsWith("pay_")
                    );

                    return new RefundGatewayResult(
                            providerRefundId,
                            RefundStatus.PENDING,
                            29900L,
                            "INR"
                    );
                });

        var result = rootRefundCreationService.createRefund(
                fixture.orderId(),
                29900L,
                key
        );

        assertTrue(result.newlyReserved());
        assertTrue(result.newlySubmitted());

        assertEquals(RefundStatus.PENDING, result.status());
        assertEquals("PENDING", refundStatus(result.refundId()));

        assertEquals(
                providerRefundId,
                jdbc.queryForObject(
                        """
                        SELECT provider_refund_id
                        FROM payment_refunds
                        WHERE refund_id = ?
                        """,
                        String.class,
                        result.refundId()
                )
        );

        verify(refundGateway, times(1))
                .submitRefund(any(RefundCommand.class));

        assertEquals(1, refundCount());
    }

    /*
     * =====================================================
     * TEST 2 — Duplicate HTTP-equivalent orchestration
     * requests must not create another provider refund.
     * =====================================================
     */
    @Test
    void shouldNotSubmitDuplicateRefundToGateway() {

        fixture = createFixture();

        String key = "refund-duplicate-" + UUID.randomUUID();

        String providerRefundId =
                "rfnd_duplicate_" +
                        UUID.randomUUID().toString().replace("-", "");

        when(refundGateway.submitRefund(any(RefundCommand.class)))
                .thenReturn(
                        new RefundGatewayResult(
                                providerRefundId,
                                RefundStatus.PENDING,
                                29900L,
                                "INR"
                        )
                );

        var first = rootRefundCreationService.createRefund(
                fixture.orderId(),
                29900L,
                key
        );

        var second = rootRefundCreationService.createRefund(
                fixture.orderId(),
                29900L,
                key
        );

        assertEquals(first.refundId(), second.refundId());

        assertTrue(first.newlyReserved());
        assertTrue(first.newlySubmitted());

        assertFalse(second.newlyReserved());
        assertFalse(second.newlySubmitted());

        assertEquals(RefundStatus.PENDING, second.status());

        assertEquals(1, refundCount());

        assertEquals(
                "PENDING",
                refundStatus(first.refundId())
        );

        /*
         * The external refund operation occurred once.
         */
        verify(refundGateway, times(1))
                .submitRefund(any(RefundCommand.class));
    }

    /*
     * =====================================================
     * TEST 3 — A gateway timeout must preserve
     * the reserved amount and avoid duplicate submission.
     * =====================================================
     */
    @Test
    void shouldPreserveUnknownRefundAfterGatewayTimeout() {

        fixture = createFixture();

        String key = "refund-timeout-" + UUID.randomUUID();

        when(refundGateway.submitRefund(any(RefundCommand.class)))
                .thenThrow(
                        new IllegalStateException(
                                "Simulated Razorpay network timeout"
                        )
                );

        var first = rootRefundCreationService.createRefund(
                fixture.orderId(),
                29900L,
                key
        );

        assertEquals(RefundStatus.UNKNOWN, first.status());
        assertTrue(first.newlySubmitted());

        assertEquals(
                "UNKNOWN",
                refundStatus(first.refundId())
        );

        /*
         * An UNKNOWN refund still reserves balance.
         */
        var accounting = accountingService.calculate(
                fixture.paymentAttemptId()
        );

        assertEquals(29900L, accounting.inFlightMinor());
        assertEquals(50000L, accounting.availableMinor());

        /*
         * Retrying the same request must not blindly
         * send another refund to Razorpay.
         */
        var retry = rootRefundCreationService.createRefund(
                fixture.orderId(),
                29900L,
                key
        );

        assertEquals(first.refundId(), retry.refundId());
        assertEquals(RefundStatus.UNKNOWN, retry.status());

        assertFalse(retry.newlyReserved());
        assertFalse(retry.newlySubmitted());

        verify(refundGateway, times(1))
                .submitRefund(any(RefundCommand.class));

        assertEquals(1, refundCount());
    }

    /*
     * =====================================================
     * TEST 4 — Resume an existing RESERVED refund
     * without creating another refund record.
     * =====================================================
     */
    @Test
    void shouldResumePreviouslyReservedRefund() {

        fixture = createFixture();

        String key = "refund-resume-" + UUID.randomUUID();

        /*
         * Simulate an interruption after reservation
         * commits, before gateway submission begins.
         */
        var reservation = refundService.reserveRefund(
                fixture.orderId(),
                29900L,
                key
        );

        assertTrue(reservation.newlyReserved());

        assertEquals(
                "RESERVED",
                refundStatus(reservation.refundId())
        );

        String providerRefundId =
                "rfnd_resumed_" +
                        UUID.randomUUID().toString().replace("-", "");

        when(refundGateway.submitRefund(any(RefundCommand.class)))
                .thenReturn(
                        new RefundGatewayResult(
                                providerRefundId,
                                RefundStatus.PENDING,
                                29900L,
                                "INR"
                        )
                );

        /*
         * The retry finds the existing reservation,
         * claims it, and submits it exactly once.
         */
        var result = rootRefundCreationService.createRefund(
                fixture.orderId(),
                29900L,
                key
        );

        assertEquals(
                reservation.refundId(),
                result.refundId()
        );

        assertFalse(result.newlyReserved());
        assertTrue(result.newlySubmitted());

        assertEquals(RefundStatus.PENDING, result.status());

        assertEquals(
                "PENDING",
                refundStatus(result.refundId())
        );

        assertEquals(1, refundCount());

        verify(refundGateway, times(1))
                .submitRefund(any(RefundCommand.class));
    }



}
