package com.simbirsoft.partners.notification.application;

import com.simbirsoft.partners.localization.application.PublishedRegistrationContentLookup;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.Claim;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.Settings;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.State;
import com.simbirsoft.partners.partner.application.PartnerEmailRecipient;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;

@Service
@Profile("!auth-test")
public class PartnerEmailService {
    private static final int MAX_ATTEMPTS = 5;
    private static final Pattern EMAIL = Pattern.compile("[^@\\s,;<>\\p{Cntrl}]+@[^@\\s,;<>\\p{Cntrl}]+\\.[^@\\s,;<>\\p{Cntrl}]+");
    private static final Duration CONFIGURATION_DELAY = Duration.ofMinutes(15);
    private final PartnerEmailQueue queue;
    private final PartnerMailGateway gateway;
    private final PartnerEmailRecipient recipients;
    private final PublishedRegistrationContentLookup publishedContent;
    private final URI portalUrl;
    private final PartnerMailCredentials credentials;

    public PartnerEmailService(PartnerEmailQueue queue, PartnerMailGateway gateway, PartnerEmailRecipient recipients,
            PublishedRegistrationContentLookup publishedContent,
            @Value("${partners.notifications.portal-url:}") String portalUrl, PartnerMailCredentials credentials) {
        this.credentials = credentials;
        this.queue = queue;
        this.gateway = gateway;
        this.recipients = recipients;
        this.publishedContent = publishedContent;
        this.portalUrl = parsePortalUrl(portalUrl);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void enqueue(PartnerEmailEvent event) {
        queue.enqueue(event);
    }

    public Status status() {
        return new Status(queue.settings(), gateway.configured(), portalUrl != null,
                queue.counts(), queue.lastOutcome().orElse(null));
    }

    public Status update(Settings update) {
        return update(update, null);
    }

    public Status update(Settings update, String newKey) {
        if (update.hourlyLimit() < 1 || update.dailyLimit() < update.hourlyLimit()
                || update.dailyLimit() > 1_000_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid email limits");
        }
        if (!update.senderEmail().isBlank() && !validEmail(update.senderEmail())
                || update.senderName().codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid sender");
        }
        if (update.enabled() && (!validEmail(update.senderEmail()) || update.senderName().isBlank()
                || (newKey == null && !gateway.configured()) || portalUrl == null)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email provider is not configured");
        }
        byte[] encryptedKey = newKey == null ? null : credentials.protect(newKey);
        boolean updated = encryptedKey == null ? queue.update(update) : queue.update(update, encryptedKey);
        if (!updated) throw new ResponseStatusException(HttpStatus.CONFLICT, "Email settings have changed");
        return status();
    }

    public void deliverNext() {
        if (gateway.configured() && portalUrl != null) queue.claim().ifPresent(this::deliver);
    }

    private void deliver(Claim claim) {
        var event = claim.event();
        Optional<PartnerEmailRecipient.Address> recipient = recipient(event);
        if (recipient.isEmpty() || !validEmail(recipient.get().email())) {
            queue.finish(claim, State.SUPPRESSED, "SUPPRESSED", false, Duration.ZERO);
            return;
        }
        var address = recipient.get();
        var copy = copy(event.type(), address.locale());
        if (copy.isEmpty()) {
            queue.finish(claim, State.CONFIGURATION, "TEMPLATE_MISSING", false, CONFIGURATION_DELAY);
            return;
        }
        var settings = queue.reserve(claim);
        if (settings.isEmpty()) {
            queue.finish(claim, State.QUEUED, null, false, Duration.ofMinutes(1));
            return;
        }
        var sender = settings.get();
        var template = copy.get();
        var outcome = gateway.send(new PartnerMailGateway.Message(sender.senderEmail(), sender.senderName(),
                address.email(), template.subject(), template.html(), claim.id().toString()));
        recordOutcome(claim, outcome);
    }

    private void recordOutcome(Claim claim, PartnerMailGateway.Outcome outcome) {
        String code = outcome.result().name();
        switch (outcome.result()) {
            case ACCEPTED -> queue.finish(claim, State.ACCEPTED, code, true, Duration.ZERO);
            case REJECTED -> queue.finish(claim, State.FAILED, code, true, Duration.ZERO);
            case UNCERTAIN -> queue.finish(claim, State.UNCERTAIN, code, true, Duration.ZERO);
            case CONFIGURATION_ERROR -> queue.finish(claim, State.CONFIGURATION, code, false, CONFIGURATION_DELAY);
            case RATE_LIMITED -> queue.rateLimited(claim, outcome.retryAfter());
            case TEMPORARY_FAILURE -> {
                if (claim.attempts() + 1 >= MAX_ATTEMPTS) {
                    queue.finish(claim, State.FAILED, code, true, Duration.ZERO);
                } else {
                    Duration backoff = Duration.ofMinutes(1L << claim.attempts());
                    Duration delay = outcome.retryAfter().compareTo(backoff) > 0 ? outcome.retryAfter() : backoff;
                    queue.finish(claim, State.QUEUED, code, true, delay);
                }
            }
        }
    }

    private Optional<PartnerEmailRecipient.Address> recipient(PartnerEmailEvent event) {
        if (event.previousContact() != null) return Optional.of(recipients.previous(event.previousContact(), event.locale()));
        if (event.applicationId() != null) return recipients.registration(event.applicationId(), event.revision());
        return recipients.profile(event.profileId(), event.provider(), event.subject());
    }

    private Optional<Copy> copy(String type, String locale) {
        if (locale == null || !java.util.Set.of("RU", "KZ", "EN").contains(locale.toUpperCase(Locale.ROOT))) {
            return Optional.empty();
        }
        String prefix = "notifications.email." + type.toLowerCase(Locale.ROOT);
        return publishedContent.findPublished(locale).flatMap(content -> {
            var strings = content.strings();
            String subject = strings.getOrDefault(prefix + ".subject", "").strip();
            String body = strings.getOrDefault(prefix + ".body", "").strip();
            String link = strings.getOrDefault("notifications.email.link", "").strip();
            if (subject.isEmpty() || subject.length() > 255 || subject.codePoints().anyMatch(Character::isISOControl)
                    || body.isEmpty() || link.isEmpty()) return Optional.empty();
            URI destination = portalUrl.resolve(destination(type));
            String html = "<p>" + HtmlUtils.htmlEscape(body) + "</p><p><a href=\""
                    + HtmlUtils.htmlEscape(destination.toASCIIString()) + "\">" + HtmlUtils.htmlEscape(link) + "</a></p>";
            return Optional.of(new Copy(subject, html));
        });
    }

    private static String destination(String type) {
        if (type.startsWith("REGISTRATION_")) return "/registration";
        if (type.startsWith("LEAD_")) return "/?section=leads";
        if (type.startsWith("STAFFING_")) return "/?section=vacancies";
        if (type.startsWith("API_KEY_")) return "/?section=apiKeys";
        return "/?section=profile";
    }

    private static URI parsePortalUrl(String value) {
        try {
            URI uri = URI.create(value.strip());
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && (uri.getPath().isEmpty() || uri.getPath().equals("/")) ? uri : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static boolean validEmail(String value) {
        return value != null && value.length() <= 254 && EMAIL.matcher(value).matches();
    }

    private record Copy(String subject, String html) {}
    public record Status(Settings settings, boolean apiKeyConfigured, boolean portalUrlConfigured,
            Map<State, Long> counts, String lastOutcome) {}
}
