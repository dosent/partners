package com.simbirsoft.partners.notification.infrastructure;

import com.simbirsoft.partners.notification.application.PartnerEmailService;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Profile("!auth-test")
public class PartnerEmailScheduler {
    private final PartnerEmailService service;

    public PartnerEmailScheduler(PartnerEmailService service) { this.service = service; }

    @Scheduled(fixedDelay = 1000, initialDelay = 1000)
    void deliverNext() {
        try {
            service.deliverNext();
        } catch (RuntimeException failure) {
            // Do not write application/contact details from exception messages into logs.
            org.slf4j.LoggerFactory.getLogger(PartnerEmailScheduler.class).warn(
                    "Partner email processing failed ({})", failure.getClass().getSimpleName());
        }
    }
}
