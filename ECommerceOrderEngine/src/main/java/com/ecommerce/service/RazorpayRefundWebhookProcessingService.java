
package com.ecommerce.service;

import com.ecommerce.model.PaymentAttempt;
import com.ecommerce.model.PaymentRefund;
import com.ecommerce.model.PaymentWebhookEvent;
import com.ecommerce.payment.integration.PaymentProvider;
import com.ecommerce.payment.integration.RefundStatus;
import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundWebhookParser;
import com.ecommerce.repository.SpringDataPaymentRefundRepository;
import com.ecommerce.repository.SpringDataPaymentWebhookEventRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RazorpayRefundWebhookProcessingService {

    private final SpringDataPaymentRefundRepository refundRepository;
    private final SpringDataPaymentWebhookEventRepository eventRepository;
    private final PaymentRefundResultService resultService;
    private final PaymentRefundRecoveryAssociationService associationService;

    public RazorpayRefundWebhookProcessingService(
            SpringDataPaymentRefundRepository refundRepository,
            SpringDataPaymentWebhookEventRepository eventRepository,
            PaymentRefundResultService resultService,
            PaymentRefundRecoveryAssociationService associationService
    ) {
        this.refundRepository = refundRepository;
        this.eventRepository = eventRepository;
        this.resultService = resultService;
        this.associationService = associationService;
    }

    /*
     * Call only after verifying the raw Razorpay
     * webhook signature.
     *
     * All database changes happen in one transaction.
     */
    @Transactional
    public void processRefundOutcome(
            RazorpayRefundWebhookParser.ParsedRefundEvent event
    ) {

        if (event == null || event.snapshot() == null) {
            throw new IllegalArgumentException(
                    "Verified refund event is required"
            );
        }

        VerifiedRefundSnapshot snapshot = event.snapshot();

        boolean processed =
                "refund.processed".equals(event.eventType())
                        && snapshot.status() == RefundStatus.SUCCEEDED;

        boolean failed =
                "refund.failed".equals(event.eventType())
                        && snapshot.status() == RefundStatus.FAILED;

        if (!processed && !failed) {
            throw new IllegalArgumentException(
                    "Invalid Razorpay refund outcome"
            );
        }

        /*
         * Insert the event first.
         *
         * The unique index prevents two workers
         * from processing the same event ID.
         *
         * A subsequent exception rolls this insert back.
         */
        PaymentWebhookEvent webhookEvent =
                new PaymentWebhookEvent(
                        PaymentProvider.RAZORPAY,
                        event.eventId(),
                        event.eventType()
                );

        eventRepository.saveAndFlush(webhookEvent);

        String localRefundId = snapshot.localRefundId();

        PaymentRefund refund;

        if (localRefundId != null) {

            // New refunds include the local ID in notes.
            refund = refundRepository
                    .findByRefundIdForUpdate(localRefundId)
                    .orElseThrow(() ->
                            new IllegalStateException(
                                    "Referenced local refund not found"
                            )
                    );

        } else {

            /*
             * Legacy refunds might have no notes.
             * Resolve them only through an existing
             * provider refund ID association.
             */
            PaymentRefund existing = refundRepository
                    .findByProviderRefundId(
                            snapshot.providerRefundId()
                    )
                    .orElseThrow(() ->
                            new IllegalStateException(
                                    "Unlinked legacy refund requires investigation"
                            )
                    );

            localRefundId = existing.getRefundId();

            refund = refundRepository
                    .findByRefundIdForUpdate(localRefundId)
                    .orElseThrow(() ->
                            new IllegalStateException(
                                    "Local refund changed during processing"
                            )
                    );
        }

        PaymentAttempt attempt = refund.getPaymentAttempt();

        if (attempt == null
                || attempt.getProvider() != PaymentProvider.RAZORPAY) {
            throw new IllegalStateException(
                    "Refund does not belong to Razorpay"
            );
        }

        if (!snapshot.providerPaymentId().equals(
                attempt.getProviderPaymentId())) {
            throw new IllegalStateException(
                    "Webhook payment ID mismatch"
            );
        }

        if (refund.getAmountMinor() != snapshot.amountMinor()
                || !refund.getCurrency().equals(
                snapshot.currency())) {
            throw new IllegalStateException(
                    "Webhook refund amount or currency mismatch"
            );
        }

        if (refund.getProviderRefundId() == null) {

            /*
             * Only explicit-reference refunds reach
             * this path.
             *
             * The association service performs its
             * own validation under the same transaction.
             */
            associationService.associateRecoveredRefund(
                    localRefundId,
                    snapshot
            );

        } else {

            resultService.recordVerifiedSnapshot(
                    localRefundId,
                    snapshot
            );
        }

        webhookEvent.markProcessed();
        eventRepository.flush();
    }
}
