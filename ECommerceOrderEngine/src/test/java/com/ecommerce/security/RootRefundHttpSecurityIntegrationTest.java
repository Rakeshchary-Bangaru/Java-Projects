
package com.ecommerce.security;

import com.ecommerce.service.PaymentRefundAccountingService;
import com.ecommerce.service.RootRefundHistoryService;
import com.ecommerce.service.RootRefundSummaryService;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;

import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.ecommerce.service.RootRefundCreationService;
import com.ecommerce.payment.integration.RefundStatus;

import com.ecommerce.service.RootRefundReconciliationService;
import com.ecommerce.service.PaymentRefundResultService;
import com.ecommerce.exception.ResourceNotFoundException;

import com.ecommerce.exception.RefundNotEligibleException;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request
        .SecurityMockMvcRequestPostProcessors.user;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.get;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RootRefundHttpSecurityIntegrationTest {

    private static final long ORDER_ID = 123L;

    private static final String ENDPOINT =
            "/api/root/orders/" + ORDER_ID + "/refund-summary";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RootRefundSummaryService summaryService;

    @MockitoBean
    private RootRefundCreationService creationService;
    @MockitoBean
    private RootRefundHistoryService historyService;

    @MockitoBean
    private RootRefundReconciliationService reconciliationService;

    private RootRefundSummaryService.RootRefundSummary
    sampleSummary() {

        var accounting =
                new PaymentRefundAccountingService.RefundAccountingSummary(
                        456L,
                        "INR",
                        79900L,
                        29900L,
                        20000L,
                        30000L,
                        PaymentRefundAccountingService.RefundCoverage.PARTIAL
                );

        return new RootRefundSummaryService.RootRefundSummary(
                ORDER_ID,
                accounting
        );
    }

    /*
     * TEST 1: ROOT can access the refund summary.
     */
    @Test
    void shouldAllowRootToReadRefundSummary()
            throws Exception {

        when(summaryService.getSummary(ORDER_ID))
                .thenReturn(sampleSummary());

        mockMvc.perform(
                        get(ENDPOINT)
                                .with(user("root")
                                        .roles("ROOT"))
                                .accept(MediaType.APPLICATION_JSON)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId")
                        .value(123))
                .andExpect(jsonPath("$.accounting.currency")
                        .value("INR"))
                .andExpect(jsonPath("$.accounting.capturedMinor")
                        .value(79900))
                .andExpect(jsonPath("$.accounting.succeededMinor")
                        .value(29900))
                .andExpect(jsonPath("$.accounting.availableMinor")
                        .value(30000))
                .andExpect(jsonPath("$.accounting.coverage")
                        .value("PARTIAL"));

        verify(summaryService).getSummary(ORDER_ID);
    }

    /*
     * TEST 2: SELLER_ADMIN must not access
     * the global ROOT refund summary.
     */
    @Test
    void shouldRejectSellerAdmin()
            throws Exception {

        mockMvc.perform(
                        get(ENDPOINT)
                                .with(user("seller")
                                        .roles("SELLER_ADMIN"))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(summaryService);
    }

    /*
     * TEST 3: CUSTOMER must not access
     * another administrative endpoint.
     */
    @Test
    void shouldRejectCustomer()
            throws Exception {

        mockMvc.perform(
                        get(ENDPOINT)
                                .with(user("customer")
                                        .roles("CUSTOMER"))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(summaryService);
    }

    /*
     * TEST 4: IT_SUPPORT has no permission
     * to access ROOT financial information.
     */
    @Test
    void shouldRejectItSupport()
            throws Exception {

        mockMvc.perform(
                        get(ENDPOINT)
                                .with(user("support")
                                        .roles("IT_SUPPORT"))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(summaryService);
    }

    /*
     * TEST 5: Unauthenticated requests
     * must not access the endpoint.
     */
    @Test
    void shouldRejectUnauthenticatedRequest()
            throws Exception {

        mockMvc.perform(get(ENDPOINT))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(summaryService);
    }



    private static final String CREATE_ENDPOINT =
            "/api/root/orders/" + ORDER_ID + "/refunds";

    private static final String REFUND_REQUEST = """
        {
          "amountMinor": 29900,
          "idempotencyKey": "root-refund-test-001"
        }
        """;

    /*
     * TEST 1 — ROOT can initiate a refund.
     */
    @Test
    void shouldAllowRootToCreateRefund() throws Exception {

        when(creationService.createRefund(
                ORDER_ID,
                29900L,
                "root-refund-test-001"
        )).thenReturn(
                new RootRefundCreationService.RootRefundCreationResult(
                        "refund-test-123",
                        ORDER_ID,
                        29900L,
                        "INR",
                        RefundStatus.PENDING,
                        true,
                        true
                )
        );

        mockMvc.perform(
                        post(CREATE_ENDPOINT)
                                .with(user("root").roles("ROOT"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(REFUND_REQUEST)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundId")
                        .value("refund-test-123"))
                .andExpect(jsonPath("$.amountMinor")
                        .value(29900))
                .andExpect(jsonPath("$.status")
                        .value("PENDING"))
                .andExpect(jsonPath("$.newlySubmitted")
                        .value(true));

        verify(creationService).createRefund(
                ORDER_ID,
                29900L,
                "root-refund-test-001"
        );
    }

    /*
     * TEST 2 — SELLER_ADMIN cannot initiate
     * a ROOT-level refund.
     */
    @Test
    void shouldRejectSellerRefundCreation() throws Exception {

        mockMvc.perform(
                        post(CREATE_ENDPOINT)
                                .with(user("seller")
                                        .roles("SELLER_ADMIN"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(REFUND_REQUEST)
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(creationService);
    }

    /*
     * TEST 3 — Unauthenticated requests
     * cannot initiate refunds.
     */
    @Test
    void shouldRejectUnauthenticatedRefundCreation()
            throws Exception {

        mockMvc.perform(
                        post(CREATE_ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(REFUND_REQUEST)
                )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(creationService);
    }

    /*
     * TEST 4 — Invalid amounts are rejected
     * before calling the refund service.
     */
    @Test
    void shouldRejectInvalidRefundAmount() throws Exception {

        String invalidRequest = """
            {
              "amountMinor": 0,
              "idempotencyKey": "root-refund-invalid-001"
            }
            """;

        mockMvc.perform(
                        post(CREATE_ENDPOINT)
                                .with(user("root").roles("ROOT"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(invalidRequest)
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(creationService);
    }


    @Test
    void shouldAllowRootToReadRefundHistory() throws Exception {

        when(historyService.getHistory(ORDER_ID))
                .thenReturn(List.of(
                        new RootRefundHistoryService.RefundHistoryItem(
                                "refund-test-123",
                                "rfnd_test_123",
                                29900L,
                                "INR",
                                RefundStatus.SUCCEEDED,
                                java.time.OffsetDateTime.parse(
                                        "2026-12-06T03:00:00Z"
                                ),
                                java.time.OffsetDateTime.parse(
                                        "2026-12-06T03:05:00Z"
                                )
                        )
                ));

        mockMvc.perform(
                        get("/api/root/orders/" + ORDER_ID + "/refunds")
                                .with(user("root").roles("ROOT"))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].refundId")
                        .value("refund-test-123"))
                .andExpect(jsonPath("$[0].amountMinor")
                        .value(29900))
                .andExpect(jsonPath("$[0].status")
                        .value("SUCCEEDED"));

        verify(historyService).getHistory(ORDER_ID);
    }

    @Test
    void shouldRejectSellerAdminFromRefundHistory() throws Exception {

        mockMvc.perform(
                        get("/api/root/orders/" + ORDER_ID + "/refunds")
                                .with(user("seller").roles("SELLER_ADMIN"))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(historyService);
    }


    /*
     * =========================================================
     * ROOT REFUND RECONCILIATION HTTP SECURITY TESTS
     * =========================================================
     */

    private static final String TEST_REFUND_ID =
            "refund-test-123";

    private static final String RECONCILE_ENDPOINT =
            "/api/root/orders/"
                    + ORDER_ID
                    + "/refunds/"
                    + TEST_REFUND_ID
                    + "/reconcile";

    /*
     * TEST 1
     *
     * ROOT can reconcile an existing refund.
     */
    @Test
    void shouldAllowRootToReconcileRefund()
            throws Exception {

        when(reconciliationService.reconcile(
                ORDER_ID,
                TEST_REFUND_ID
        )).thenReturn(
                new PaymentRefundResultService.RefundResult(
                        TEST_REFUND_ID,
                        "rfnd_test_123",
                        100L,
                        "INR",
                        RefundStatus.SUCCEEDED,
                        true
                )
        );

        mockMvc.perform(
                        post(RECONCILE_ENDPOINT)
                                .with(user("root").roles("ROOT"))
                                .accept(MediaType.APPLICATION_JSON)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundId")
                        .value(TEST_REFUND_ID))
                .andExpect(jsonPath("$.providerRefundId")
                        .value("rfnd_test_123"))
                .andExpect(jsonPath("$.amountMinor")
                        .value(100))
                .andExpect(jsonPath("$.currency")
                        .value("INR"))
                .andExpect(jsonPath("$.status")
                        .value("SUCCEEDED"))
                .andExpect(jsonPath("$.changed")
                        .value(true));

        verify(reconciliationService, times(1))
                .reconcile(
                        ORDER_ID,
                        TEST_REFUND_ID
                );
    }

    /*
     * TEST 2
     *
     * CUSTOMER cannot reconcile refunds.
     */
    @Test
    void shouldRejectCustomerRefundReconciliation()
            throws Exception {

        mockMvc.perform(
                        post(RECONCILE_ENDPOINT)
                                .with(user("customer")
                                        .roles("CUSTOMER"))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(reconciliationService);
    }

    /*
     * TEST 3
     *
     * SELLER_ADMIN cannot reconcile refunds.
     */
    @Test
    void shouldRejectSellerRefundReconciliation()
            throws Exception {

        mockMvc.perform(
                        post(RECONCILE_ENDPOINT)
                                .with(user("seller")
                                        .roles("SELLER_ADMIN"))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(reconciliationService);
    }

    /*
     * TEST 4
     *
     * IT_SUPPORT cannot reconcile refunds.
     */
    @Test
    void shouldRejectSupportRefundReconciliation()
            throws Exception {

        mockMvc.perform(
                        post(RECONCILE_ENDPOINT)
                                .with(user("support")
                                        .roles("IT_SUPPORT"))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(reconciliationService);
    }

    /*
     * TEST 5
     *
     * Unauthenticated requests must be rejected.
     */
    @Test
    void shouldRejectUnauthenticatedRefundReconciliation()
            throws Exception {

        mockMvc.perform(
                        post(RECONCILE_ENDPOINT)
                )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(reconciliationService);
    }

    /*
     * TEST 6
     *
     * The endpoint must not expose a refund
     * that does not belong to the supplied order.
     *
     * The mocked service represents an ownership
     * check rejecting the mismatch.
     */
    @Test
    void shouldReturnNotFoundForDifferentOrderRefund()
            throws Exception {

        when(reconciliationService.reconcile(
                ORDER_ID,
                TEST_REFUND_ID
        )).thenThrow(
                new ResourceNotFoundException(
                        "Refund not found for the selected order"
                )
        );

        mockMvc.perform(
                        post(RECONCILE_ENDPOINT)
                                .with(user("root").roles("ROOT"))
                )
                .andExpect(status().isNotFound());

        verify(reconciliationService, times(1))
                .reconcile(
                        ORDER_ID,
                        TEST_REFUND_ID
                );
    }


    @Test
    void shouldReturnConflictForIneligibleRefundSummary()
            throws Exception {

        when(summaryService.getSummary(ORDER_ID))
                .thenThrow(new RefundNotEligibleException(
                        "Order must have exactly one captured Razorpay payment"
                ));

        mockMvc.perform(
                        get(ENDPOINT)
                                .with(user("root").roles("ROOT"))
                )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value(
                                "Order must have exactly one captured Razorpay payment"
                        ));

        verify(summaryService).getSummary(ORDER_ID);
    }

    @Test
    void shouldReturnConflictForIneligibleRefundHistory()
            throws Exception {

        when(historyService.getHistory(ORDER_ID))
                .thenThrow(new RefundNotEligibleException(
                        "Order must have exactly one captured Razorpay payment"
                ));

        mockMvc.perform(
                        get("/api/root/orders/" + ORDER_ID + "/refunds")
                                .with(user("root").roles("ROOT"))
                )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value(
                                "Order must have exactly one captured Razorpay payment"
                        ));

        verify(historyService).getHistory(ORDER_ID);
    }



}
