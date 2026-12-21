package com.simbirsoft.partners.localization.api;

import com.simbirsoft.partners.localization.application.RegistrationContentService.TranslationCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashMap;
import java.util.Map;

@Schema(description = "Переводы интерфейса для трёх черновиков регистрации")
public record RegistrationTranslationsRequest(
        @NotNull @Size(min = 3, max = 3) Map<@NotBlank String, @NotNull @Valid LocaleTranslations> locales) {
    public Map<String, TranslationCommand> toCommands() {
        Map<String, TranslationCommand> commands = new LinkedHashMap<>();
        locales.forEach((locale, value) ->
                commands.put(locale, new TranslationCommand(value.expectedDraftVersion(), value.strings())));
        return commands;
    }

    @Schema(description = "Строки языка и версия черновика на момент предпросмотра")
    public record LocaleTranslations(
            @NotNull @PositiveOrZero Long expectedDraftVersion,
            @NotNull @Size(max = 500)
            Map<@NotBlank @Size(max = 120) String, @NotBlank @Size(max = 12000) String> strings) { }
}
