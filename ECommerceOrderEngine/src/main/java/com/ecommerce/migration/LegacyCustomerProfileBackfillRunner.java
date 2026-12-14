package com.ecommerce.migration;

import com.ecommerce.security.model.UserAccount;
import com.ecommerce.security.repository.UserAccountRepository;
import com.ecommerce.service.CustomerProfileService;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(
        name = "app.maintenance.customer-profile-backfill",
        havingValue = "true"
)
public class LegacyCustomerProfileBackfillRunner
        implements ApplicationRunner {

    private final UserAccountRepository userAccountRepository;
    private final CustomerProfileService customerProfileService;

    public LegacyCustomerProfileBackfillRunner(
            UserAccountRepository userAccountRepository,
            CustomerProfileService customerProfileService
    ) {
        this.userAccountRepository = userAccountRepository;
        this.customerProfileService = customerProfileService;
    }

    @Override
    public void run(ApplicationArguments args) {

        List<Long> legacyAccountIds = List.of(1L, 2L, 3L);

        for (Long userId : legacyAccountIds) {

            UserAccount user = userAccountRepository
                    .findById(userId)
                    .orElseThrow(() ->
                            new IllegalStateException(
                                    "Legacy user not found: " + userId
                            )
                    );

            String displayName = user.getEmail()
                    .substring(0, user.getEmail().indexOf('@'));

            customerProfileService.ensureCustomerProfile(
                    user,
                    displayName
            );

            System.out.println(
                    "Customer profile ensured for user ID " + userId
            );
        }
    }
}