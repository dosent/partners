package com.simbirsoft.partners.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import com.simbirsoft.partners.localization.application.PublishedRegistrationContentLookup;
import com.simbirsoft.partners.localization.application.PublishedRegistrationContentLookup.PublishedRegistrationContent;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.Claim;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.Settings;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.State;
import com.simbirsoft.partners.notification.application.PartnerMailGateway.Outcome;
import com.simbirsoft.partners.notification.application.PartnerMailGateway.Result;
import com.simbirsoft.partners.partner.application.PartnerEmailRecipient;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

class PartnerEmailServiceTest {
    private final PartnerEmailQueue queue = mock(PartnerEmailQueue.class);
    private final PartnerMailGateway gateway = mock(PartnerMailGateway.class);
    private final PartnerEmailRecipient recipients = mock(PartnerEmailRecipient.class);
    private final PublishedRegistrationContentLookup copy = mock(PublishedRegistrationContentLookup.class);
    private final PartnerEmailService service = new PartnerEmailService(queue, gateway, recipients, copy,
            "https://portal.example.test", mock(PartnerMailCredentials.class));
    private final Settings settings = new Settings(true, "from@example.test", "Test", 100, 500, 8);
    private final UUID profile = UUID.randomUUID();
    private final PartnerEmailEvent event = PartnerEmailEvent.profile("LEAD_WON", UUID.randomUUID(), "", profile);

    @BeforeEach void configured() { when(gateway.configured()).thenReturn(true); }

    @Test
    void messagesUseOnlyOwnerAddressAndEscapedPublishedCopy() {
        var claim = prepare(event, 0, "owner@example.test", "EN");
        when(gateway.send(any())).thenReturn(new Outcome(Result.ACCEPTED));
        service.deliverNext();
        var message = ArgumentCaptor.forClass(PartnerMailGateway.Message.class);
        verify(gateway).send(message.capture());
        assertThat(message.getValue().to()).isEqualTo("owner@example.test");
        assertThat(message.getValue().tag()).isEqualTo(claim.id().toString());
        assertThat(message.getValue().html()).contains("&lt;script&gt;", "https://portal.example.test/");
        assertThat(message.getValue().html()).doesNotContain("<script>", profile.toString());
        verify(recipients, never()).registration(any(), anyInt());
        verify(queue).finish(claim, State.ACCEPTED, "ACCEPTED", true, Duration.ZERO);
    }

    @Test
    void suppressedRecipientDoesNotConsumeQuotaOrSend() {
        var claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), event, 0);
        when(queue.claim()).thenReturn(Optional.of(claim));
        when(recipients.profile(profile, null, null)).thenReturn(Optional.empty());
        service.deliverNext();
        verify(queue).finish(claim, State.SUPPRESSED, "SUPPRESSED", false, Duration.ZERO);
        verify(queue, never()).reserve(any());
        verify(gateway, never()).send(any());
    }

    @Test
    void missingLocaleTemplateWaitsWithoutSendingOrFallingBack() {
        var claim = prepare(event, 0, "owner@example.test", "KZ");
        when(copy.findPublished("KZ")).thenReturn(Optional.empty());
        service.deliverNext();
        verify(queue).finish(claim, State.CONFIGURATION, "TEMPLATE_MISSING", false, Duration.ofMinutes(15));
        verify(copy, never()).findPublished("RU");
        verify(gateway, never()).send(any());
    }

    @Test
    void definiteTemporaryFailureRetriesButExhaustionIsTerminal() {
        var first = prepare(event, 2, "owner@example.test", "RU");
        when(gateway.send(any())).thenReturn(new Outcome(Result.TEMPORARY_FAILURE));
        service.deliverNext();
        verify(queue).finish(first, State.QUEUED, "TEMPORARY_FAILURE", true, Duration.ofMinutes(4));

        var last = prepare(event, 4, "owner@example.test", "RU");
        service.deliverNext();
        verify(queue).finish(last, State.FAILED, "TEMPORARY_FAILURE", true, Duration.ZERO);
    }

    @Test
    void rateLimitPausesDeliveryAndAnUncertainOutcomeIsNeverAutomaticallyRetried() {
        var claim = prepare(event, 0, "owner@example.test", "RU");
        when(gateway.send(any())).thenReturn(new Outcome(Result.RATE_LIMITED, Duration.ofMinutes(3)),
                new Outcome(Result.UNCERTAIN));
        service.deliverNext();
        verify(queue).rateLimited(claim, Duration.ofMinutes(3));
        service.deliverNext();
        verify(queue).finish(claim, State.UNCERTAIN, "UNCERTAIN", true, Duration.ZERO);
    }

    @Test
    void reserveRechecksPauseAndDoesNotCallProviderAfterSettingsChange() {
        var claim = prepare(event, 0, "owner@example.test", "RU");
        when(queue.reserve(claim)).thenReturn(Optional.empty());
        service.deliverNext();
        verify(queue).finish(claim, State.QUEUED, null, false, Duration.ofMinutes(1));
        verify(gateway, never()).send(any());
    }

    @Test
    void activationRequiresConfiguredServerAndDetectsVersionConflict() {
        when(gateway.configured()).thenReturn(false);
        assertThatThrownBy(() -> service.update(settings)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Email provider is not configured");
        verify(queue, never()).update(any());
        when(gateway.configured()).thenReturn(true);
        assertThatThrownBy(() -> service.update(settings)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Email settings have changed");
    }

    @Test
    void deliveryUsesTheSavedPortalAddressFromTheReservedSettings() {
        prepare(event, 0, "owner@example.test", "EN");
        var saved = new Settings(true, "from@example.test", "Test", 100, 500, 9,
                "https://new-portal.example.test:8088");
        when(queue.reserve(any())).thenReturn(Optional.of(saved));
        when(gateway.send(any())).thenReturn(new Outcome(Result.ACCEPTED));

        service.deliverNext();

        var message = ArgumentCaptor.forClass(PartnerMailGateway.Message.class);
        verify(gateway).send(message.capture());
        assertThat(message.getValue().html()).contains("https://new-portal.example.test:8088/?section=leads");
    }

    @Test
    void rejectsAnInvalidPortalAddressBeforeWritingEvenWhenDeliveryIsDisabled() {
        var invalid = new Settings(false, "", "", 100, 500, 8, "http://portal.example.test");
        assertThatThrownBy(() -> service.update(invalid))
                .isInstanceOf(com.simbirsoft.partners.shared.api.FieldValidationException.class)
                .hasMessageContaining("Invalid HTTPS portal URL");
        verifyNoInteractions(queue);
    }

    private Claim prepare(PartnerEmailEvent value, int attempts, String email, String locale) {
        var claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), value, attempts);
        when(queue.claim()).thenReturn(Optional.of(claim));
        when(queue.reserve(claim)).thenReturn(Optional.of(settings));
        when(recipients.profile(value.profileId(), value.provider(), value.subject()))
                .thenReturn(Optional.of(new PartnerEmailRecipient.Address(email, locale)));
        when(copy.findPublished(locale)).thenReturn(Optional.of(new PublishedRegistrationContent(locale, 1,
                Map.of("notifications.email.lead_won.subject", "Status",
                        "notifications.email.lead_won.body", "<script>",
                        "notifications.email.link", "Open portal"),
                Map.of(), null, "", "", Instant.EPOCH)));
        return claim;
    }
}
