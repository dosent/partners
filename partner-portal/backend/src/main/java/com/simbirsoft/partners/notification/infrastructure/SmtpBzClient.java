package com.simbirsoft.partners.notification.infrastructure;

import com.simbirsoft.partners.notification.application.PartnerMailGateway;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;

@Component
@Profile("!auth-test")
public class SmtpBzClient implements PartnerMailGateway {
    private static final String ENDPOINT = "https://api.smtp.bz/v1/smtp/send";
    private static final Duration MAX_RETRY_AFTER = Duration.ofHours(24);
    private static final Logger LOG = LoggerFactory.getLogger(SmtpBzClient.class);
    private final WebClient client;
    private final Supplier<String> keySupplier;

    @Autowired
    public SmtpBzClient(WebClient.Builder builder, StoredPartnerMailCredentials credentials) {
        this(builder, credentials::currentKey);
    }

    SmtpBzClient(WebClient.Builder builder, Supplier<String> keySupplier) {
        client = builder.build();
        this.keySupplier = keySupplier;
    }

    @Override public boolean configured() { return !keySupplier.get().isEmpty(); }

    @Override
    public Outcome send(Message message) {
        String key = keySupplier.get();
        if (key.isEmpty()) return new Outcome(Result.CONFIGURATION_ERROR);
        var body = new MultipartBodyBuilder();
        body.part("from", message.from());
        body.part("name", message.name());
        body.part("to", message.to());
        body.part("subject", message.subject());
        body.part("html", message.html());
        body.part("tag", message.tag());
        try {
            var outcome = client.post().uri(ENDPOINT)
                    .header(HttpHeaders.AUTHORIZATION, key)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(BodyInserters.fromMultipartData(body.build()))
                    .exchangeToMono(response -> {
                        int status = response.statusCode().value();
                        return response.releaseBody().thenReturn(switch (status) {
                            case 200 -> new Outcome(Result.ACCEPTED);
                            case 401, 403 -> new Outcome(Result.CONFIGURATION_ERROR);
                            case 429 -> new Outcome(Result.RATE_LIMITED, retryAfter(response.headers().asHttpHeaders()));
                            case 503 -> response.headers().asHttpHeaders().getFirst(HttpHeaders.RETRY_AFTER) != null
                                    ? new Outcome(Result.TEMPORARY_FAILURE, retryAfter(response.headers().asHttpHeaders()))
                                    : new Outcome(Result.UNCERTAIN);
                            case 400, 404, 422 -> new Outcome(Result.REJECTED);
                            default -> new Outcome(Result.UNCERTAIN);
                        });
                    }).block(Duration.ofSeconds(15));
            return outcome == null ? new Outcome(Result.UNCERTAIN) : outcome;
        } catch (RuntimeException requestFailed) {
            for (Throwable cause = requestFailed; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.net.ConnectException || cause instanceof java.net.UnknownHostException) {
                    return new Outcome(Result.TEMPORARY_FAILURE);
                }
            }
            // A timeout or lost response may follow acceptance. Do not retry blindly or log request data.
            return new Outcome(Result.UNCERTAIN);
        }
    }

    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) return Duration.ofHours(1);
        try {
            return clampRetryAfter(Duration.ofSeconds(Math.max(60, Long.parseLong(value))));
        } catch (NumberFormatException ignored) {
            try {
                Duration delay = Duration.between(Instant.now(), ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
                return clampRetryAfter(delay.compareTo(Duration.ofMinutes(1)) < 0 ? Duration.ofMinutes(1) : delay);
            } catch (java.time.format.DateTimeParseException invalid) {
                return Duration.ofHours(1);
            }
        }
    }

    private static Duration clampRetryAfter(Duration delay) {
        if (delay.compareTo(MAX_RETRY_AFTER) > 0) {
            LOG.warn("[FIX] Retry-After {} exceeds maximum, clamped to {}", delay, MAX_RETRY_AFTER);
            return MAX_RETRY_AFTER;
        }
        return delay;
    }
}
