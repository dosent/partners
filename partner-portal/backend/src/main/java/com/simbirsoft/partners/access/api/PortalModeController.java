package com.simbirsoft.partners.access.api;

import com.simbirsoft.partners.access.application.PortalMode;
import com.simbirsoft.partners.access.application.PortalModeService;
import com.simbirsoft.partners.access.application.PortalModeStore.Setting;
import com.simbirsoft.partners.access.application.StaffPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Portal mode", description = "Публичный режим портала и его администрирование")
public class PortalModeController {
    public static final String PUBLIC_PATH = "/api/v1/public/portal-mode";
    public static final String ADMIN_PATH = "/api/v1/admin/portal-mode";
    private final PortalModeService service;

    public PortalModeController(PortalModeService service) {
        this.service = service;
    }

    @GetMapping(PUBLIC_PATH)
    @Operation(summary = "Получить текущий публичный режим портала")
    public ResponseEntity<PublicMode> publicMode() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new PublicMode(service.current().mode()));
    }

    @GetMapping(ADMIN_PATH)
    @Operation(summary = "Получить настройки режима портала")
    @ApiResponse(responseCode = "403", description = "Недостаточно прав")
    public ResponseEntity<AdminMode> adminMode() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(AdminMode.from(service.current()));
    }

    @PutMapping(ADMIN_PATH)
    @Operation(summary = "Изменить текущий режим портала")
    @ApiResponse(responseCode = "403", description = "Недостаточно прав")
    @ApiResponse(responseCode = "409", description = "Настройка изменилась после чтения")
    public AdminMode update(@AuthenticationPrincipal StaffPrincipal actor, @Valid @RequestBody UpdateMode request) {
        return AdminMode.from(service.update(request.mode(), request.expectedVersion(), actor.username()));
    }

    @Schema(description = "Публичный режим портала")
    public record PublicMode(PortalMode mode) {}

    @Schema(description = "Текущий режим и сведения о последнем изменении")
    public record AdminMode(PortalMode mode, long version, String updatedBy, Instant updatedAt) {
        static AdminMode from(Setting setting) {
            return new AdminMode(setting.mode(), setting.version(), setting.updatedBy(), setting.updatedAt());
        }
    }

    @Schema(description = "Новый режим и версия прочитанной настройки")
    public record UpdateMode(@NotNull PortalMode mode, @NotNull @PositiveOrZero Long expectedVersion) {}
}
