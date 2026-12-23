package com.simbirsoft.partners.staffing.api;

import com.simbirsoft.partners.access.application.StaffPrincipal;
import com.simbirsoft.partners.staffing.application.StaffingDeliveryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!auth-test")
@RequestMapping("/api/v1/admin/staffing-deliveries")
@Tag(name = "Staffing CV delivery")
@ApiResponse(responseCode = "403", description = "Требуется право отправки CV")
public class StaffingDeliveryAdminController {
    private final StaffingDeliveryService delivery;

    public StaffingDeliveryAdminController(StaffingDeliveryService delivery) { this.delivery = delivery; }

    @GetMapping
    @Operation(summary = "Получить очередь отправки CV")
    public StaffingRequestQueuePageResponse queue(@AuthenticationPrincipal StaffPrincipal actor,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return StaffingRequestQueuePageResponse.from(delivery.queue(actor, page, size));
    }

    @GetMapping("/{requestId}")
    @Operation(summary = "Получить состав подбора и подготовленные CV")
    public StaffingDeliveryService.Selection selection(@AuthenticationPrincipal StaffPrincipal actor, @PathVariable UUID requestId) {
        return delivery.selection(actor, requestId);
    }

    @PutMapping(value = "/{requestId}/copies/{linkId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Подготовить партнёрскую копию CV")
    public StaffingDeliveryService.Selection prepare(@AuthenticationPrincipal StaffPrincipal actor,
            @PathVariable UUID requestId, @PathVariable UUID linkId, @RequestParam @Min(0) long expectedVersion,
            @RequestPart org.springframework.web.multipart.MultipartFile file) throws IOException {
        return delivery.prepare(actor, requestId, linkId, expectedVersion,
                file.getOriginalFilename(), file.getContentType(), file.getBytes());
    }

    @DeleteMapping("/{requestId}/copies/{linkId}")
    @Operation(summary = "Убрать подготовленную копию CV")
    public StaffingDeliveryService.Selection remove(@AuthenticationPrincipal StaffPrincipal actor,
            @PathVariable UUID requestId, @PathVariable UUID linkId, @RequestParam @Min(0) long expectedVersion) {
        return delivery.remove(actor, requestId, linkId, expectedVersion);
    }

    @PostMapping("/{requestId}/send")
    @Operation(summary = "Отправить подготовленные CV партнёру")
    @ApiResponse(responseCode = "409", description = "Отсутствуют CV, заявка изменена или уже отправлена")
    public StaffingDeliveryService.Selection send(@AuthenticationPrincipal StaffPrincipal actor,
            @PathVariable UUID requestId, @Valid @RequestBody SendRequest command) {
        return delivery.send(actor, requestId, command.expectedVersion());
    }

    @GetMapping("/{requestId}/originals/{linkId}")
    @Operation(summary = "Скачать внутреннее CV для подготовки копии")
    public ResponseEntity<byte[]> original(@AuthenticationPrincipal StaffPrincipal actor,
            @PathVariable UUID requestId, @PathVariable UUID linkId) {
        var file = delivery.original(actor, requestId, linkId);
        return download(file.fileName(), file.contentType(), file.bytes());
    }

    @GetMapping("/{requestId}/prepared/{copyId}")
    @Operation(summary = "Проверить подготовленную копию CV")
    public ResponseEntity<byte[]> prepared(@AuthenticationPrincipal StaffPrincipal actor,
            @PathVariable UUID requestId, @PathVariable UUID copyId) {
        var file = delivery.prepared(actor, requestId, copyId);
        return download(file.fileName(), file.contentType(), file.bytes());
    }

    static ResponseEntity<byte[]> download(String name, String contentType, byte[] bytes) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(name, StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff").body(bytes);
    }

    @Schema(description = "Ожидаемая версия заявки перед отправкой")
    public record SendRequest(@NotNull @Min(0) Long expectedVersion) { }
}
