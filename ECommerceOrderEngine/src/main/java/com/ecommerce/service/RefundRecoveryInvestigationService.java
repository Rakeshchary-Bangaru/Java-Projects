
package com.ecommerce.service;

import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import com.ecommerce.payment.integration.razorpay.RazorpayRefundGateway;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class RefundRecoveryInvestigationService {

    private static final int PAGE_SIZE = 50;
    private static final int MAX_PAGES = 200;

    private final RazorpayRefundGateway gateway;
    private final RefundRecoveryCorrelationService correlationService;

    public RefundRecoveryInvestigationService(
            RazorpayRefundGateway gateway,
            RefundRecoveryCorrelationService correlationService
    ) {
        this.gateway = gateway;
        this.correlationService = correlationService;
    }

    public record InvestigationReport(
            String providerPaymentId,
            int providerRefundCount,
            List<RefundRecoveryCorrelationService.MatchResult> matches,
            List<String> unlinkedLocalRefundIds,
            List<String> unobservedProviderRefundIds
    ) {}

    /*
     * Read-only provider investigation.
     *
     * Never submit a refund or change MySQL state.
     * External calls must not execute inside a
     * Spring-managed transaction.
     */
    @Transactional(propagation = Propagation.NEVER)
    public InvestigationReport investigate(
            String providerPaymentId,
            List<RefundRecoveryCorrelationService.LocalRefundReference>
                    localRefunds
    ) {

        if (providerPaymentId == null
                || !providerPaymentId.matches(
                "pay_[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "Valid provider payment ID is required"
            );
        }

        if (localRefunds == null) {
            throw new IllegalArgumentException(
                    "Local refund references are required"
            );
        }

        List<RefundRecoveryCorrelationService.LocalRefundReference>
                locals = List.copyOf(localRefunds);

        // Every local reference must belong to this payment.
        for (var local : locals) {
            if (!providerPaymentId.equals(
                    local.providerPaymentId())) {
                throw new IllegalArgumentException(
                        "Local refund belongs to a different payment"
                );
            }
        }

        List<VerifiedRefundSnapshot> allProviderRefunds =
                new ArrayList<>();

        boolean completed = false;

        /*
         * Fetch pages sequentially.
         * A failed page fails the entire investigation.
         */
        for (int page = 0; page < MAX_PAGES; page++) {

            int skip = page * PAGE_SIZE;

            List<VerifiedRefundSnapshot> fetched =
                    gateway.listVerifiedRefundsForPayment(
                            providerPaymentId,
                            PAGE_SIZE,
                            skip
                    );

            if (fetched == null
                    || fetched.size() > PAGE_SIZE) {
                throw new IllegalStateException(
                        "Invalid provider refund page"
                );
            }

            allProviderRefunds.addAll(fetched);

            if (fetched.size() < PAGE_SIZE) {
                completed = true;
                break;
            }
        }

        if (!completed) {
            throw new IllegalStateException(
                    "Refund investigation exceeded pagination limit"
            );
        }

        /*
         * Correlation rejects duplicates and conflicts.
         * It never matches by amount alone.
         */
        var matches = correlationService.correlate(
                allProviderRefunds,
                locals
        );

        Set<String> observedProviderIds =
                new HashSet<>();

        for (var providerRefund : allProviderRefunds) {
            observedProviderIds.add(
                    providerRefund.providerRefundId()
            );
        }

        List<String> unlinkedLocalIds =
                new ArrayList<>();

        List<String> unobservedProviderIds =
                new ArrayList<>();

        for (var local : locals) {

            String savedProviderId =
                    local.providerRefundId();

            if (savedProviderId == null
                    || savedProviderId.isBlank()) {

                unlinkedLocalIds.add(local.refundId());

            } else if (!observedProviderIds.contains(
                    savedProviderId)) {

                unobservedProviderIds.add(savedProviderId);
            }
        }

        return new InvestigationReport(
                providerPaymentId,
                allProviderRefunds.size(),
                List.copyOf(matches),
                List.copyOf(unlinkedLocalIds),
                List.copyOf(unobservedProviderIds)
        );
    }
}
