package com.simbirsoft.partners.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.simbirsoft.partners.notification.application.PartnerEmailEvent;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.Settings;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(properties = {
        "partners.notifications.smtp-bz-key=",
        "partners.notifications.key-encryption-key=",
        "partners.notifications.portal-url=https://portal.example.test"
})
@Testcontainers
class PartnerEmailOutboxTransactionTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired ApplicationEventPublisher events;
    @Autowired PlatformTransactionManager transactions;
    @Autowired PartnerEmailQueue queue;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void enableQueue() {
        jdbc.update("DELETE FROM partner_email_attempt");
        jdbc.update("DELETE FROM partner_email_outbox");
        var settings = queue.settings();
        assertThat(queue.update(new Settings(true, "from@example.test", "Portal", 100, 500,
                settings.version()))).isTrue();
    }

    @Test
    void outboxRowIsInsertedBeforeCommitAndDuplicatesAreIgnored() {
        var event = PartnerEmailEvent.profile("LEAD_WON", UUID.randomUUID(), "rev-1", UUID.randomUUID());
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            events.publishEvent(event);
            assertThat(outboxCount(event.key())).isZero();
        });
        assertThat(outboxCount(event.key())).isEqualTo(1);

        new TransactionTemplate(transactions).executeWithoutResult(status -> events.publishEvent(event));
        assertThat(outboxCount(event.key())).isEqualTo(1);
    }

    @Test
    void outboxInsertParticipatesInTheBusinessTransactionAndIsRolledBack() {
        var event = PartnerEmailEvent.profile("LEAD_WON", UUID.randomUUID(), "rev-2", UUID.randomUUID());
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            events.publishEvent(event);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public int getOrder() { return org.springframework.core.Ordered.LOWEST_PRECEDENCE; }

                @Override public void beforeCommit(boolean readOnly) {
                    assertThat(outboxCount(event.key())).isEqualTo(1);
                    throw new IllegalStateException("simulated commit failure");
                }
            });
        })).isInstanceOf(IllegalStateException.class).hasMessage("simulated commit failure");
        assertThat(outboxCount(event.key())).isZero();
    }

    private long outboxCount(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM partner_email_outbox WHERE event_key = ?", Long.class, key);
    }
}
