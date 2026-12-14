
package com.ecommerce.repository;

import com.ecommerce.model.PaymentRefund;

import org.springframework.data.jpa.repository.JpaRepository;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SpringDataPaymentRefundRepository
        extends JpaRepository<PaymentRefund, Long> {

    Optional<PaymentRefund> findByRefundId(
            String refundId
    );

    Optional<PaymentRefund> findByIdempotencyKey(
            String idempotencyKey
    );

    Optional<PaymentRefund> findByProviderRefundId(
            String providerRefundId
    );

    List<PaymentRefund> findByPaymentAttempt_IdOrderByIdAsc(
            long paymentAttemptId
    );


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT r
    FROM PaymentRefund r
    WHERE r.refundId = :refundId
    """)
    Optional<PaymentRefund> findByRefundIdForUpdate(
            @Param("refundId") String refundId
    );

    boolean existsByRefundIdAndPaymentAttempt_Order_Id(
            String refundId,
            Long orderId
    );

}
