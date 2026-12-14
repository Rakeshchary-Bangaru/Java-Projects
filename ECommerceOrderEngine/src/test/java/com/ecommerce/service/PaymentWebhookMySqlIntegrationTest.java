
package com.ecommerce.service;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class PaymentWebhookMySqlIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private String newEventId() {
        return "evt_mysql_" + UUID.randomUUID();
    }

    private void insertEvent(String eventId) {
        jdbc.update("""
                INSERT INTO payment_webhook_events
                    (provider, provider_event_id,
                     event_type, processing_status)
                VALUES (?, ?, ?, ?)
                """,
                "RAZORPAY",
                eventId,
                "payment.captured",
                "RECEIVED"
        );
    }

    private int countEvents(String eventId) {
        Integer count = jdbc.queryForObject("""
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

    private void deleteEvent(String eventId) {
        jdbc.update("""
                DELETE FROM payment_webhook_events
                WHERE provider = ?
                  AND provider_event_id = ?
                """,
                "RAZORPAY",
                eventId
        );
    }

    @Test
    void shouldPersistWebhookEventToMySql() {

        String eventId = newEventId();

        try {
            insertEvent(eventId);

            assertEquals(1, countEvents(eventId));

        } finally {
            deleteEvent(eventId);
        }
    }

    @Test
    void shouldRejectDuplicateProviderEventId() {

        String eventId = newEventId();

        try {
            insertEvent(eventId);

            assertThrows(
                    DataIntegrityViolationException.class,
                    () -> insertEvent(eventId)
            );

            // Only the original record should exist.
            assertEquals(1, countEvents(eventId));

        } finally {
            deleteEvent(eventId);
        }
    }

    @Test
    void shouldRollbackWebhookInsertOnFailure() {

        String eventId = newEventId();

        try {
            assertThrows(
                    IllegalStateException.class,
                    () -> transactionTemplate.executeWithoutResult(
                            status -> {
                                insertEvent(eventId);

                                assertEquals(
                                        1,
                                        countEvents(eventId)
                                );

                                throw new IllegalStateException(
                                        "Simulated processing failure"
                                );
                            }
                    )
            );

            // The transaction must have rolled back.
            assertEquals(0, countEvents(eventId));

        } finally {
            deleteEvent(eventId);
        }
    }
}
