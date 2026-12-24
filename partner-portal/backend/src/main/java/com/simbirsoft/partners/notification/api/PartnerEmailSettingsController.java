package com.simbirsoft.partners.notification.api;

import com.simbirsoft.partners.notification.application.PartnerEmailQueue.Settings;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.State;
import com.simbirsoft.partners.notification.application.PartnerEmailService;
import com.simbirsoft.partners.notification.application.PartnerEmailService.Status;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.simbirsoft.partners.shared.api.FieldValidationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("!auth-test")
@RequestMapping("/api/v1/admin/partner-email-settings")
@Tag(name = "Почтовые уведомления партнёров")
public class PartnerEmailSettingsController {
    private final PartnerEmailService service;

    public PartnerEmailSettingsController(PartnerEmailService service) { this.service = service; }

    @GetMapping
    @Operation(summary = "Получить настройки и состояние очереди")
    @ApiResponse(responseCode = "403", description = "Требуются права системного администратора")
    public SettingsResponse get() { return SettingsResponse.from(service.status()); }

    @PutMapping
    @Operation(summary = "Сохранить настройки отправки")
    @ApiResponse(responseCode = "409", description = "Настройки изменились или отсутствует серверная конфигурация")
    @ApiResponse(responseCode = "403", description = "Требуются права системного администратора")
    public SettingsResponse update(@Valid @RequestBody SettingsRequest update, HttpServletRequest request) {
        String key = update.smtpBzKey() == null ? "" : update.smtpBzKey().strip();
        if (!key.isEmpty() && !request.isSecure()) {
            throw new FieldValidationException(HttpStatus.FORBIDDEN, "SMTP_KEY_HTTPS_REQUIRED",
                    "smtpBzKey", "HTTPS is required to save the SMTP.BZ key");
        }
        if (key.codePoints().anyMatch(value -> value < 33 || value > 126)) {
            throw new FieldValidationException("SMTP_KEY_INVALID", "smtpBzKey", "Invalid SMTP.BZ key");
        }
        return SettingsResponse.from(service.update(new Settings(update.enabled(), update.senderEmail().strip(),
                update.senderName().strip(), update.hourlyLimit(), update.dailyLimit(), update.expectedVersion(),
                update.portalUrl() == null ? null : update.portalUrl().strip()),
                key.isEmpty() ? null : key));
    }

    @Schema(description = "Изменение настроек отправки и необязательная замена ключа SMTP.BZ")
    public record SettingsRequest(@NotNull Boolean enabled, @NotNull @Size(max = 254) String senderEmail,
            @NotNull @Size(max = 120) String senderName, @NotNull @Min(1) @Max(1_000_000) Integer hourlyLimit,
            @NotNull @Min(1) @Max(1_000_000) Integer dailyLimit, @NotNull @Min(0) Long expectedVersion,
            @Size(max = 512) @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) String smtpBzKey,
            @Size(max = 2048) @Schema(description = "HTTPS-адрес. Пустая строка сбрасывает сохранённый адрес")
            String portalUrl) {
        @Override public String toString() { return "SettingsRequest[expectedVersion=" + expectedVersion + "]"; }
    }

    @Schema(description = "Настройки и состояние очереди без ключа и данных получателей")
    public record SettingsResponse(boolean enabled, String senderEmail, String senderName,
            int hourlyLimit, int dailyLimit, long version, boolean apiKeyConfigured, boolean portalUrlConfigured, String portalUrl,
            Map<State, Long> counts, String lastOutcome) {
        static SettingsResponse from(Status status) {
            var value = status.settings();
            return new SettingsResponse(value.enabled(), value.senderEmail(), value.senderName(),
                    value.hourlyLimit(), value.dailyLimit(), value.version(), status.apiKeyConfigured(),
                    status.portalUrl() != null, status.portalUrl(), status.counts(), status.lastOutcome());
        }
    }
}
