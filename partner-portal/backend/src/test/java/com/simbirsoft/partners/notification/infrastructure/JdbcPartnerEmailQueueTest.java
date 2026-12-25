package com.simbirsoft.partners.notification.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import com.simbirsoft.partners.notification.application.PartnerEmailEvent;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.Settings;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.State;
import com.simbirsoft.partners.shared.persistence.QueryHelper;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@JdbcTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JdbcPartnerEmailQueue.class, QueryHelper.class})
class JdbcPartnerEmailQueueTest {
    @Container static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired PartnerEmailQueue queue;
    @Autowired JdbcTemplate jdbc;

    @Test
    void settingsVersionAndOwnerReferenceAreStoredWithoutDuplicateDelivery() {
        var owner = UUID.randomUUID();
        var event = PartnerEmailEvent.profile("LEAD_WON", UUID.randomUUID(), "", owner);
        queue.enqueue(event);
        assertThat(queue.counts()).isEmpty();
        var enabled = enable(100, 500);
        assertThat(queue.update(enabled)).isFalse();

        queue.enqueue(event);
        queue.enqueue(event);
        assertThat(queue.counts()).containsEntry(State.QUEUED, 1L);
        var claim = queue.claim().orElseThrow();
        assertThat(claim.event().profileId()).isEqualTo(owner);
        assertThat(queue.reserve(claim)).isPresent();
        queue.finish(claim, State.ACCEPTED, "ACCEPTED", true, Duration.ZERO);
        assertThat(queue.claim()).isEmpty();
        assertThat(queue.counts()).containsEntry(State.ACCEPTED, 1L);
    }

    @Test
    void rollingQuotaAndRetryAfterPreventNewClaimsWithoutDroppingMail() {
        enable(1, 2);
        queue.enqueue(PartnerEmailEvent.profile("LEAD_CREATED", UUID.randomUUID(), "", UUID.randomUUID()));
        queue.enqueue(PartnerEmailEvent.profile("LEAD_CREATED", UUID.randomUUID(), "", UUID.randomUUID()));

        var first = queue.claim().orElseThrow();
        assertThat(queue.reserve(first)).isPresent();
        queue.rateLimited(first, Duration.ofMinutes(2));
        assertThat(queue.claim()).isEmpty();

        jdbc.update("UPDATE partner_email_settings SET provider_paused_until = now() WHERE id = 1");
        assertThat(queue.claim()).isEmpty();
        jdbc.update("UPDATE partner_email_attempt SET started_at = now() - interval '61 minutes'");
        var second = queue.claim().orElseThrow();
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(queue.reserve(second)).isPresent();
        queue.finish(second, State.UNCERTAIN, "UNCERTAIN", true, Duration.ZERO);
        assertThat(queue.counts()).containsEntry(State.QUEUED, 1L).containsEntry(State.UNCERTAIN, 1L);
        assertThat(queue.claim()).isEmpty();
    }

    @Test
    void staleWorkerCannotFinishExpiredClaimAndDisabledQueueKeepsPendingRows() {
        enable(100, 500);
        queue.enqueue(PartnerEmailEvent.profile("LEAD_CREATED", UUID.randomUUID(), "", UUID.randomUUID()));
        queue.enqueue(PartnerEmailEvent.profile("LEAD_CREATED", UUID.randomUUID(), "", UUID.randomUUID()));
        var claim = queue.claim().orElseThrow();
        var settings = queue.settings();
        queue.update(new Settings(false, settings.senderEmail(), settings.senderName(), 100, 500, settings.version()));
        assertThat(queue.reserve(claim)).isEmpty();
        jdbc.update("UPDATE partner_email_outbox SET due_at = now() WHERE id = ?", claim.id());
        assertThat(queue.claim()).isEmpty();
        queue.finish(claim, State.ACCEPTED, "ACCEPTED", true, Duration.ZERO);
        assertThat(queue.counts()).containsEntry(State.QUEUED, 2L);
    }

    @Test
    void interruptedClaimWithoutReservedAttemptReturnsToQueue() {
        enable(100, 500);
        var contact = new byte[]{1, 2, 3};
        queue.enqueue(PartnerEmailEvent.contact(UUID.randomUUID(), UUID.randomUUID().toString(), contact, "RU"));
        var claim = queue.claim().orElseThrow();
        var settings = queue.settings();
        queue.update(new Settings(false, settings.senderEmail(), settings.senderName(), 100, 500, settings.version()));
        jdbc.update("UPDATE partner_email_outbox SET due_at = now() WHERE id = ?", claim.id());
        assertThat(queue.claim()).isEmpty();

        var row = jdbc.queryForMap(
                "SELECT state, outcome, previous_contact FROM partner_email_outbox WHERE id = ?", claim.id());
        assertThat(row.get("state")).isEqualTo("QUEUED");
        assertThat(row.get("outcome")).isEqualTo("WORKER_INTERRUPTED");
        assertThat((byte[]) row.get("previous_contact")).containsExactly(1, 2, 3);
    }

    @Test
    void interruptedClaimAfterReservedAttemptIsQuarantinedAndClearsPreviousContact() {
        enable(100, 500);
        queue.enqueue(PartnerEmailEvent.contact(UUID.randomUUID(), UUID.randomUUID().toString(),
                new byte[]{4, 5}, "RU"));
        var claim = queue.claim().orElseThrow();
        assertThat(queue.reserve(claim)).isPresent();
        jdbc.update("UPDATE partner_email_outbox SET due_at = now() WHERE id = ?", claim.id());
        assertThat(queue.claim()).isEmpty();

        var row = jdbc.queryForMap(
                "SELECT state, outcome, previous_contact FROM partner_email_outbox WHERE id = ?", claim.id());
        assertThat(row.get("state")).isEqualTo("UNCERTAIN");
        assertThat(row.get("outcome")).isEqualTo("WORKER_INTERRUPTED");
        assertThat(row.get("previous_contact")).isNull();
    }

    @Test
    void replacesTheKeyOnlyWithTheCurrentSettingsVersion() {
        var settings = queue.settings();
        assertThat(queue.encryptedKey()).isEmpty();
        assertThat(queue.update(settings, new byte[] {1, 2, 3})).isTrue();
        assertThat(queue.update(settings, new byte[] {4})).isFalse();
        assertThat(queue.update(queue.settings())).isTrue();
        assertThat(queue.encryptedKey().orElseThrow()).containsExactly(1, 2, 3);
    }

    @Test
    void savesKeepsAndClearsThePortalUrlUsingTheSettingsVersion() {
        var url = "https://portal.example.test:8088";
        var update = new Settings(false, "", "", 100, 500, queue.settings().version(), url);
        assertThat(queue.update(update)).isTrue();
        assertThat(queue.settings().portalUrl()).isEqualTo(url);
        assertThat(queue.update(new Settings(false, "", "", 100, 500, update.version(), ""))).isFalse();

        assertThat(queue.update(new Settings(false, "", "", 100, 500, queue.settings().version()))).isTrue();
        assertThat(queue.settings().portalUrl()).isEqualTo(url);

        assertThat(queue.update(new Settings(false, "", "", 100, 500, queue.settings().version(), ""))).isTrue();
        assertThat(queue.settings().portalUrl()).isNull();
    }

    private Settings enable(int hourly, int daily) {
        var settings = new Settings(true, "from@example.test", "Test", hourly, daily, queue.settings().version());
        assertThat(queue.update(settings)).isTrue();
        return settings;
    }
}
