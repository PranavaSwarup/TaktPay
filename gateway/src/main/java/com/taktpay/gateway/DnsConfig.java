package com.taktpay.gateway;

import java.time.Duration;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class DnsConfig {

    /**
     * A service that is recreated, for example by a deploy, can get a new IP address. Docker says that addresses
     * may be remembered for 10 minutes, and until then the gateway would answer 503 although the service is
     * fine. So we ask again after 5 seconds.
     */
    @Bean
    HttpClientCustomizer forgetAddressesQuickly() {
        return client -> client.resolver(dns -> dns.cacheMaxTimeToLive(Duration.ofSeconds(5)));
    }
}
