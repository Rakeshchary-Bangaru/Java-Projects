
package com.ecommerce.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("payment-reconcile")
public class RazorpayOneTimeReconciliationRunner
        implements ApplicationRunner {

    private final RazorpayPaymentReconciliationService service;

    @Value("${payment.reconcile.order-id}")
    private long orderId;

    @Value("${payment.reconcile.payment-id}")
    private String paymentId;

    public RazorpayOneTimeReconciliationRunner(
            RazorpayPaymentReconciliationService service) {
        this.service = service;
    }

    @Override
    public void run(ApplicationArguments args) {
        service.reconcile(orderId, paymentId);
        System.out.println(
                "Razorpay payment reconciliation completed for order "
                        + orderId
        );
    }
}
