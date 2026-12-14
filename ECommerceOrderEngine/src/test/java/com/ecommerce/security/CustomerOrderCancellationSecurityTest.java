
package com.ecommerce.security;

import com.ecommerce.exception.OrderCancellationConflictException;
import com.ecommerce.exception.ResourceNotFoundException;
import com.ecommerce.security.model.AuthProvider;
import com.ecommerce.security.model.Role;
import com.ecommerce.security.model.UserAccount;
import com.ecommerce.security.repository.UserAccountRepository;
import com.ecommerce.service.OrderCancellationService;
import com.ecommerce.service.OrderCancellationService.CancellationResult;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;

import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CustomerOrderCancellationSecurityTest {

    private static final long ORDER_ID = 123456L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @MockitoBean
    private OrderCancellationService cancellationService;

    private UserAccount createUser(Role role) {

        UserAccount user = new UserAccount(
                "cancel-security-" + UUID.randomUUID() + "@test.com",
                "test-only-password-hash",
                role,
                AuthProvider.LOCAL
        );

        return userAccountRepository.saveAndFlush(user);
    }

    private String createToken(UserAccount user) {

        Instant now = Instant.now();

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("https://ecommerce-order-engine")
                .subject(user.getEmail())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(900))
                .claim("userId", user.getId())
                .claim("role", user.getRole().name())
                .claim("authVersion", user.getAuthVersion())
                .claim("jti", UUID.randomUUID().toString())
                .build();

        JwsHeader header = JwsHeader
                .with(MacAlgorithm.HS256)
                .type("JWT")
                .build();

        return jwtEncoder.encode(
                JwtEncoderParameters.from(header, claims)
        ).getTokenValue();
    }

    private String bearer(UserAccount user) {
        return "Bearer " + createToken(user);
    }

    @Test
    void shouldRejectRequestWithoutJwt() throws Exception {

        mockMvc.perform(
                post("/api/customer/orders/{id}/cancel", ORDER_ID)
        ).andExpect(status().isUnauthorized());

        verifyNoInteractions(cancellationService);
    }

    @Test
    void shouldRejectMalformedJwt() throws Exception {

        mockMvc.perform(
                post("/api/customer/orders/{id}/cancel", ORDER_ID)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                "Bearer invalid.jwt.token"
                        )
        ).andExpect(status().isUnauthorized());

        verifyNoInteractions(cancellationService);
    }


    @Test
    void shouldAllowItSupportToCancelOwnOrder()
            throws Exception {

        UserAccount user = createUser(Role.IT_SUPPORT);

        when(cancellationService.cancelUnpaidOrder(
                ORDER_ID,
                user.getId()
        )).thenReturn(CancellationResult.CANCELLED);

        mockMvc.perform(
                        post("/api/customer/orders/{id}/cancel", ORDER_ID)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(user)
                                )
                )
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.orderId").value(ORDER_ID)
                )
                .andExpect(
                        jsonPath("$.status").value("CANCELLED")
                );

        verify(cancellationService).cancelUnpaidOrder(
                ORDER_ID,
                user.getId()
        );
    }


    @Test
    void shouldAllowCustomerToCancelOwnedOrder()
            throws Exception {

        UserAccount user = createUser(Role.CUSTOMER);

        when(cancellationService.cancelUnpaidOrder(
                ORDER_ID,
                user.getId()
        )).thenReturn(CancellationResult.CANCELLED);

        mockMvc.perform(
                        post("/api/customer/orders/{id}/cancel", ORDER_ID)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(user)
                                )
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(ORDER_ID))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        verify(cancellationService).cancelUnpaidOrder(
                ORDER_ID,
                user.getId()
        );
    }

    @Test
    void shouldReturnAlreadyCancelled() throws Exception {

        UserAccount user = createUser(Role.CUSTOMER);

        when(cancellationService.cancelUnpaidOrder(
                ORDER_ID,
                user.getId()
        )).thenReturn(CancellationResult.ALREADY_CANCELLED);

        mockMvc.perform(
                        post("/api/customer/orders/{id}/cancel", ORDER_ID)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(user)
                                )
                )
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.status")
                                .value("ALREADY_CANCELLED")
                );
    }

    @Test
    void shouldRejectCancellationOfAnotherCustomersOrder()
            throws Exception {

        UserAccount user = createUser(Role.CUSTOMER);

        when(cancellationService.cancelUnpaidOrder(
                ORDER_ID,
                user.getId()
        )).thenThrow(
                new AccessDeniedException(
                        "You cannot cancel another customer's order"
                )
        );

        mockMvc.perform(
                post("/api/customer/orders/{id}/cancel", ORDER_ID)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                bearer(user)
                        )
        ).andExpect(status().isForbidden());
    }

    @Test
    void shouldReturnConflictForPendingPayment()
            throws Exception {

        UserAccount user = createUser(Role.CUSTOMER);

        when(cancellationService.cancelUnpaidOrder(
                ORDER_ID,
                user.getId()
        )).thenThrow(
                new OrderCancellationConflictException(
                        "Order cannot be cancelled from status: "
                                + "PAYMENT_PENDING"
                )
        );

        mockMvc.perform(
                        post("/api/customer/orders/{id}/cancel", ORDER_ID)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(user)
                                )
                )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void shouldReturnNotFoundForMissingOrder()
            throws Exception {

        UserAccount user = createUser(Role.CUSTOMER);

        when(cancellationService.cancelUnpaidOrder(
                ORDER_ID,
                user.getId()
        )).thenThrow(
                new ResourceNotFoundException(
                        "Order not found"
                )
        );

        mockMvc.perform(
                        post("/api/customer/orders/{id}/cancel", ORDER_ID)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(user)
                                )
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void shouldRejectSuspendedUser() throws Exception {

        UserAccount user = createUser(Role.CUSTOMER);

        String token = createToken(user);

        user.suspend();
        userAccountRepository.saveAndFlush(user);

        mockMvc.perform(
                post("/api/customer/orders/{id}/cancel", ORDER_ID)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                "Bearer " + token
                        )
        ).andExpect(status().isUnauthorized());

        verifyNoInteractions(cancellationService);
    }
}
