package com.ecommerce.payment.integration;

import org.springframework.stereotype.Component;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Component
public class PaymentGatewayRegistry{
    private final Map<PaymentProvider,PaymentGateway> gateways;

    public PaymentGatewayRegistry(List<PaymentGateway> implementations){
        Map<PaymentProvider,PaymentGateway> map = new EnumMap<>(PaymentProvider.class);

        for(PaymentGateway gateway : implementations){
            PaymentGateway previous = map.putIfAbsent(gateway.provider() , gateway);

            if(previous != null){
                throw new IllegalStateException("Duplicate payment gateway: " + gateway.provider());


            }
        }
        this.gateways = Map.copyOf(map);
    }

    public PaymentGateway getGateway(PaymentProvider provider){
        PaymentGateway gateway = gateways.get(provider);

        if(gateway == null){
            throw new IllegalArgumentException("Unsupported payment provider: " + provider);
        }

        return gateway;
    }
}