
package com.ecommerce.repository;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ecommerce.payment.integration.CheckoutCreationStatus;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.time.LocalDateTime;

import java.util.List;
import java.util.Optional;

public interface SpringDataPaymentAttemptRepository
        extends JpaRepository<PaymentAttempt, Long> {

    Optional<PaymentAttempt> findByAttemptId(
            String attemptId);

    List<PaymentAttempt> findByOrder_IdOrderByIdDesc(
            long orderId);

    List<PaymentAttempt> findByOrder_IdAndStatusIn(
            long orderId,
            List<PaymentStatus> statuses);

    Optional<PaymentAttempt> findByProviderAndProviderOrderId(
            PaymentProvider provider,
            String providerOrderId);

    Optional<PaymentAttempt> findByProviderAndProviderPaymentId(
            PaymentProvider provider,
            String providerPaymentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT p
            FROM PaymentAttempt p
            WHERE p.attemptId = :attemptId
            """)
    Optional<PaymentAttempt> findByAttemptIdForUpdate(@Param("attemptId") String attemptId);

    @Query("""
            SELECT p
            FROM PaymentAttempt p
            WHERE p.checkoutCreationStatus = :unknown
            OR (
                    p.checkoutCreationStatus = :inProgress
                    AND p.checkoutClaimedAt <= :cutoff
                )
           ORDER BY p.id ASC
            """)
    List<PaymentAttempt> findAttemptsNeedingReconciliation(
            @Param("unknown")
            CheckoutCreationStatus unknown,

            @Param("inProgress")
            CheckoutCreationStatus inProgress,

            @Param("cutoff")
            LocalDateTime cutoff,

            Pageable pageable
    );


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT p
        FROM PaymentAttempt p
        WHERE p.provider = :provider
          AND p.providerOrderId = :providerOrderId
        """)
    Optional<PaymentAttempt> findByProviderAndProviderOrderIdForUpdate(
            @Param("provider") PaymentProvider provider,
            @Param("providerOrderId") String providerOrderId
    );

}
