package com.simbirsoft.partners.notification.application;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface PartnerEmailQueue {
    enum State { QUEUED, SENDING, ACCEPTED, CONFIGURATION, SUPPRESSED, FAILED, UNCERTAIN }
    record Settings(boolean enabled, String senderEmail, String senderName, int hourlyLimit, int dailyLimit,
            long version, String portalUrl) {
        public Settings(boolean enabled, String senderEmail, String senderName, int hourlyLimit, int dailyLimit,
                long version) {
            this(enabled, senderEmail, senderName, hourlyLimit, dailyLimit, version, null);
        }
    }
    record Claim(UUID id, UUID attempt, PartnerEmailEvent event, int attempts) {}

    Settings settings();
    default boolean update(Settings settings) {
        return update(settings, null);
    }

    boolean update(Settings settings, byte[] encryptedKey);
    Optional<byte[]> encryptedKey();
    Map<State, Long> counts();
    Optional<String> lastOutcome();
    void enqueue(PartnerEmailEvent event);
    Optional<Claim> claim();
    Optional<Settings> reserve(Claim claim);
    void finish(Claim claim, State state, String outcome, boolean attempted, Duration delay);
    void rateLimited(Claim claim, Duration delay);
}
