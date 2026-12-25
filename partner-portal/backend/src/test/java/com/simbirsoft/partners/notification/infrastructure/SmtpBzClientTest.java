package com.simbirsoft.partners.notification.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import com.simbirsoft.partners.notification.application.PartnerMailGateway.Message;
import com.simbirsoft.partners.notification.application.PartnerMailGateway.Result;
import java.net.ConnectException;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class SmtpBzClientTest {
    private static final Message MESSAGE = new Message("test@example.test", "Test", "owner@example.test",
            "Test subject", "<p>Message</p>", "test-tag");

    @Test
    void usesOfficialEndpointRawKeyAndMultipart() {
        var client = new SmtpBzClient(WebClient.builder().exchangeFunction(request -> {
            assertThat(request.url()).hasToString("https://api.smtp.bz/v1/smtp/send");
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("synthetic-key");
            assertThat(request.headers().getContentType()).isEqualTo(MediaType.MULTIPART_FORM_DATA);
            return Mono.just(ClientResponse.create(HttpStatus.OK).build());
        }), () -> "synthetic-key");
        assertThat(client.send(MESSAGE).result()).isEqualTo(Result.ACCEPTED);
    }

    @Test
    void mapsRateLimitAndAmbiguousServerErrorWithoutBlindRetry() {
        var limited = new SmtpBzClient(WebClient.builder().exchangeFunction(request -> Mono.just(
                ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "120").build())),
                () -> "synthetic-key");
        assertThat(limited.send(MESSAGE).retryAfter()).isEqualTo(Duration.ofMinutes(2));
        var ambiguous = new SmtpBzClient(WebClient.builder().exchangeFunction(request -> Mono.just(
                ClientResponse.create(HttpStatus.BAD_GATEWAY).build())), () -> "synthetic-key");
        assertThat(ambiguous.send(MESSAGE).result()).isEqualTo(Result.UNCERTAIN);
    }

    @Test
    void connectionRefusedIsSafeToRetryButLostResponseIsUncertain() {
        var refused = new SmtpBzClient(WebClient.builder().exchangeFunction(request ->
                Mono.error(new ConnectException())), () -> "synthetic-key");
        var unknown = new SmtpBzClient(WebClient.builder().exchangeFunction(request ->
                Mono.error(new java.io.IOException())), () -> "synthetic-key");
        assertThat(refused.send(MESSAGE).result()).isEqualTo(Result.TEMPORARY_FAILURE);
        assertThat(unknown.send(MESSAGE).result()).isEqualTo(Result.UNCERTAIN);
    }

    @Test
    void tlsHandshakeFailureStaysUncertainToAvoidUnsafeResend() {
        var client = new SmtpBzClient(WebClient.builder().exchangeFunction(request ->
                Mono.error(new RuntimeException(new SSLHandshakeException("certificate expired")))),
                () -> "synthetic-key");
        assertThat(client.send(MESSAGE).result()).isEqualTo(Result.UNCERTAIN);
    }

    @Test
    void capsExcessiveRetryAfterValuesToAvoidHaltingDelivery() {
        var numeric = new SmtpBzClient(WebClient.builder().exchangeFunction(request -> Mono.just(
                ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, "4102444800").build())), () -> "synthetic-key");
        assertThat(numeric.send(MESSAGE).retryAfter()).isEqualTo(Duration.ofHours(24));

        var farFuture = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.now(ZoneOffset.UTC).plusYears(10));
        var date = new SmtpBzClient(WebClient.builder().exchangeFunction(request -> Mono.just(
                ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, farFuture).build())), () -> "synthetic-key");
        assertThat(date.send(MESSAGE).retryAfter()).isEqualTo(Duration.ofHours(24));
    }
}
