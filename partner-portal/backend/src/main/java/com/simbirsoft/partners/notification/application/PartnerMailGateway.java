package com.simbirsoft.partners.notification.application;

import java.time.Duration;

public interface PartnerMailGateway {
    enum Result { ACCEPTED, RATE_LIMITED, TEMPORARY_FAILURE, CONFIGURATION_ERROR, REJECTED, UNCERTAIN }
    record Outcome(Result result, Duration retryAfter) {
        public Outcome(Result result) { this(result, Duration.ZERO); }
    }
    record Message(String from, String name, String to, String subject, String html, String tag) {}
    boolean configured();
    Outcome send(Message message);
}
