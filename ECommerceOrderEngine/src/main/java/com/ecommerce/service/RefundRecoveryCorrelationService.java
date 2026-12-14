
package com.ecommerce.service;

import com.ecommerce.payment.integration.VerifiedRefundSnapshot;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class RefundRecoveryCorrelationService {

    public record LocalRefundReference(
            String refundId,
            String providerRefundId,
            String providerPaymentId,
            long amountMinor,
            String currency
    ) {}

    public enum MatchDecision {
        VERIFIED_EXISTING,
        EXPLICIT_REFERENCE_CANDIDATE,
        UNMATCHED_PROVIDER,
        CONFLICT_REQUIRES_INVESTIGATION
    }

    public record MatchResult(
            VerifiedRefundSnapshot providerRefund,
            String localRefundId,
            MatchDecision decision
    ) {}

    public List<MatchResult> correlate(
            List<VerifiedRefundSnapshot> providerRefunds,
            List<LocalRefundReference> localRefunds
    ) {

        if (providerRefunds == null || localRefunds == null) {
            throw new IllegalArgumentException(
                    "Refund lists must not be null"
            );
        }

        Map<String, LocalRefundReference> byProviderId =
                new HashMap<>();

        Map<String, LocalRefundReference> byLocalId =
                new HashMap<>();

        for (LocalRefundReference local : localRefunds) {

            if (local == null
                    || local.refundId() == null
                    || local.refundId().isBlank()) {
                throw new IllegalArgumentException(
                        "Invalid local refund reference"
                );
            }

            if (byLocalId.putIfAbsent(
                    local.refundId(), local) != null) {
                throw new IllegalStateException(
                        "Duplicate local refund ID"
                );
            }

            String providerId = local.providerRefundId();

            if (providerId != null && !providerId.isBlank()) {
                if (byProviderId.putIfAbsent(
                        providerId, local) != null) {
                    throw new IllegalStateException(
                            "Duplicate saved provider refund ID"
                    );
                }
            }
        }

        Set<String> seenProviderIds = new HashSet<>();


        /*
         * Detect multiple provider refunds claiming the same
         * local refund before producing any correlation result.
         *
         * A claim may come from:
         * 1. A saved provider refund ID in MySQL.
         * 2. The local refund ID in Razorpay notes.
         *
         * This is detection only. No database state changes.
         */
        Map<String, String> claimedLocalRefunds = new HashMap<>();

        for (VerifiedRefundSnapshot provider : providerRefunds) {

            if (provider == null) {
                throw new IllegalStateException(
                        "Null provider refund"
                );
            }

            LocalRefundReference savedMatch =
                    byProviderId.get(provider.providerRefundId());

            LocalRefundReference noteMatch =
                    provider.localRefundId() == null
                            ? null
                            : byLocalId.get(provider.localRefundId());

            /*
             * The saved provider ID takes precedence.
             * Conflicting notes are handled by the existing
             * correlation validation.
             */
            LocalRefundReference matchedLocal =
                    savedMatch != null ? savedMatch : noteMatch;

            if (matchedLocal == null) {
                continue;
            }

            String previousProviderId =
                    claimedLocalRefunds.putIfAbsent(
                            matchedLocal.refundId(),
                            provider.providerRefundId()
                    );

            if (previousProviderId != null
                    && !previousProviderId.equals(
                    provider.providerRefundId())) {

                throw new IllegalStateException(
                        "Multiple provider refunds claim local refund "
                                + matchedLocal.refundId()
                );
            }
        }


        return providerRefunds.stream().map(provider -> {

            if (provider == null
                    || !seenProviderIds.add(
                    provider.providerRefundId())) {
                throw new IllegalStateException(
                        "Null or duplicate provider refund"
                );
            }

            LocalRefundReference byId =
                    byProviderId.get(provider.providerRefundId());

            String notedLocalId = provider.localRefundId();

            LocalRefundReference byNote =
                    notedLocalId == null
                            ? null
                            : byLocalId.get(notedLocalId);

            // Never accept conflicting identity references.
            if (byId != null && notedLocalId != null
                    && !byId.refundId().equals(notedLocalId)) {

                return new MatchResult(
                        provider,
                        byId.refundId(),
                        MatchDecision.CONFLICT_REQUIRES_INVESTIGATION
                );
            }

            LocalRefundReference local =
                    byId != null ? byId : byNote;

            if (local == null) {
                return new MatchResult(
                        provider,
                        null,
                        MatchDecision.UNMATCHED_PROVIDER
                );
            }

            boolean detailsMatch =
                    provider.providerPaymentId().equals(
                            local.providerPaymentId())
                            && provider.amountMinor() == local.amountMinor()
                            && provider.currency().equals(local.currency());

            if (!detailsMatch) {
                return new MatchResult(
                        provider,
                        local.refundId(),
                        MatchDecision.CONFLICT_REQUIRES_INVESTIGATION
                );
            }

            String savedProviderId = local.providerRefundId();

            if (savedProviderId != null
                    && !savedProviderId.isBlank()) {

                if (!savedProviderId.equals(
                        provider.providerRefundId())) {
                    return new MatchResult(
                            provider,
                            local.refundId(),
                            MatchDecision.CONFLICT_REQUIRES_INVESTIGATION
                    );
                }

                return new MatchResult(
                        provider,
                        local.refundId(),
                        MatchDecision.VERIFIED_EXISTING
                );
            }

            /*
             * Provider notes identify a potential local
             * refund, but a DB write is not authorized.
             */
            return new MatchResult(
                    provider,
                    local.refundId(),
                    MatchDecision.EXPLICIT_REFERENCE_CANDIDATE
            );

        }).toList();
    }
}
