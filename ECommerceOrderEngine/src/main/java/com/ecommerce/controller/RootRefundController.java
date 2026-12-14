
package com.ecommerce.controller;

import com.ecommerce.dto.RootRefundCreationRequest;
import com.ecommerce.service.RootRefundCreationService;
import com.ecommerce.service.RootRefundHistoryService;
import com.ecommerce.service.RootRefundSummaryService;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import com.ecommerce.service.RootRefundReconciliationService;
import com.ecommerce.service.PaymentRefundResultService;

import java.util.List;

@RestController
@RequestMapping("/api/root/orders")
@PreAuthorize("hasRole('ROOT')")
public class RootRefundController {

    private final RootRefundSummaryService summaryService;
    private final RootRefundCreationService creationService;
    private final RootRefundHistoryService historyService;
    private final RootRefundReconciliationService reconciliationService;

    public RootRefundController(
            RootRefundSummaryService summaryService,
            RootRefundCreationService creationService,
            RootRefundHistoryService historyService,
            RootRefundReconciliationService reconciliationService
    ) {
        this.summaryService = summaryService;
        this.creationService = creationService;
        this.historyService = historyService;
        this.reconciliationService = reconciliationService;
    }

    @GetMapping("/{orderId}/refund-summary")
    public ResponseEntity<RootRefundSummaryService.RootRefundSummary>
    getRefundSummary(@PathVariable long orderId) {

        return ResponseEntity.ok(
                summaryService.getSummary(orderId)
        );
    }

    @PostMapping("/{orderId}/refunds")
    public ResponseEntity<RootRefundCreationService.RootRefundCreationResult>
    createRefund(
            @PathVariable long orderId,
            @Valid @RequestBody RootRefundCreationRequest request
    ) {
        return ResponseEntity.ok(
                creationService.createRefund(
                        orderId,
                        request.amountMinor(),
                        request.idempotencyKey()
                )
        );
    }

    /*
     * GET /api/root/orders/{orderId}/refunds
     *
     * ROOT only.
     * Read-only.
     * Returns refunds for the selected payment attempt.
     */
    @GetMapping("/{orderId}/refunds")
    public ResponseEntity<List<RootRefundHistoryService.RefundHistoryItem>>
    getRefundHistory(@PathVariable long orderId) {

        return ResponseEntity.ok(
                historyService.getHistory(orderId)
        );
    }


    /*
     * POST /api/root/orders/{orderId}/refunds/{refundId}/reconcile
     *
     * ROOT only.
     *
     * Does not issue a new refund.
     * Fetches an existing refund's verified
     * Razorpay status and updates local accounting.
     */
    @PostMapping("/{orderId}/refunds/{refundId}/reconcile")
    public ResponseEntity<PaymentRefundResultService.RefundResult>
    reconcileRefund(
            @PathVariable long orderId,
            @PathVariable String refundId
    ) {
        return ResponseEntity.ok(
                reconciliationService.reconcile(
                        orderId,
                        refundId
                )
        );
    }

}
