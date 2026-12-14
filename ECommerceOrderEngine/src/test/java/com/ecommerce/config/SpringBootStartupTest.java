package com.ecommerce.config;

import com.ecommerce.EcommerceApplication;
import com.ecommerce.checkout.HibernateCheckoutService;
import com.ecommerce.repository.ProductRepository;
import com.ecommerce.service.ProductService;
import org.springframework.test.context.ActiveProfiles;

import org.junit.jupiter.api.Test;

import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import static org.junit.jupiter.api.Assertions.*;
@ActiveProfiles("test")
class SpringBootStartupTest {

    @Test
    void shouldStartSpringBootAndDiscoverBeans() {

        try (ConfigurableApplicationContext context =
                     SpringApplication.run(
                             EcommerceApplication.class,
                             "--spring.profiles.active=test"
                     )) {

            ProductRepository productRepository =
                    context.getBean(
                            ProductRepository.class
                    );

            ProductService productService =
                    context.getBean(
                            ProductService.class
                    );

            HibernateCheckoutService checkoutService =
                    context.getBean(
                            HibernateCheckoutService.class
                    );

            Environment environment =
                    context.getEnvironment();

            assertTrue(
                    environment.acceptsProfiles(
                            org.springframework.core.env.Profiles.of("test")
                    )
            );

            assertEquals(
                    "jdbc:mysql://localhost:3306/ecommerce_test_db",
                    environment.getProperty("spring.datasource.url")
            );


            assertNotNull(productRepository);
            assertNotNull(productService);
            assertNotNull(checkoutService);


            assertEquals(
                    "ecommerce-order-engine",
                    environment.getProperty(
                            "spring.application.name"
                    )
            );

            assertEquals(
                    "6",
                    environment.getProperty(
                            "ecommerce.version"
                    )
            );

            assertEquals(
                    "hibernate",
                    environment.getProperty(
                            "ecommerce.persistence"
                    )
            );
        }
    }
}