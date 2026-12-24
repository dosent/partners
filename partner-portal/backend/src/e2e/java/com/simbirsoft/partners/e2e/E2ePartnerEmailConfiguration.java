package com.simbirsoft.partners.e2e;

import com.simbirsoft.partners.notification.application.PartnerMailGateway;
import com.simbirsoft.partners.notification.infrastructure.SmtpBzClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("e2e")
class E2ePartnerEmailConfiguration {
    @Bean
    @Primary
    PartnerMailGateway e2ePartnerMailGateway(SmtpBzClient client) {
        return new PartnerMailGateway() {
            @Override public boolean configured() { return client.configured(); }

            @Override
            public Outcome send(Message message) {
                if (!message.to().endsWith(".test") || !message.from().endsWith(".test")) {
                    return new Outcome(Result.REJECTED);
                }
                return new Outcome(Result.ACCEPTED);
            }
        };
    }
}
