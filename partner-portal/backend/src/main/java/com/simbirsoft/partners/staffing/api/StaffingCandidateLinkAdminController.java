package com.simbirsoft.partners.staffing.api;

import com.simbirsoft.partners.access.application.StaffPrincipal;
import com.simbirsoft.partners.staffing.application.StaffingCandidateLinkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("!auth-test")
@RequestMapping("/api/v1/admin/staffing-requests/{requestId}/candidates")
@Tag(name = "Staffing request candidates", description = "Внутренний список кандидатов и прикреплённых CV")
@ApiResponses({
        @ApiResponse(responseCode = "401", description = "Требуется сессия сотрудника"),
        @ApiResponse(responseCode = "403", description = "Требуются права и назначение ответственным"),
        @ApiResponse(responseCode = "404", description = "Заявка, кандидат или привязка не найдены")
})
public class StaffingCandidateLinkAdminController {
    private final StaffingCandidateLinkService service;

    public StaffingCandidateLinkAdminController(StaffingCandidateLinkService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "Получить список кандидатов заявки и её версию")
    public CandidateLinksResponse list(@AuthenticationPrincipal StaffPrincipal actor,
            @Parameter(description = "ID заявки") @PathVariable UUID requestId) {
        return CandidateLinksResponse.from(service.list(actor, requestId));
    }

    @PostMapping
    @Operation(summary = "Привязать кандидата и выбранную версию CV к заявке")
    @ApiResponse(responseCode = "409", description = "Выбор устарел или кандидат уже привязан")
    public CandidateLinksResponse add(@AuthenticationPrincipal StaffPrincipal actor,
            @Parameter(description = "ID заявки") @PathVariable UUID requestId,
            @Valid @RequestBody CandidateLinkRequest command) {
        return CandidateLinksResponse.from(service.add(actor, requestId, command.candidateId(),
                command.cvId(), command.expectedVersion()));
    }

    @PostMapping("/complete")
    @Operation(summary = "Завершить подбор и передать CV партнёру")
    @ApiResponse(responseCode = "409", description = "Подбор не готов, уже завершён или версия заявки устарела")
    public CandidateLinksResponse complete(@AuthenticationPrincipal StaffPrincipal actor,
            @Parameter(description = "ID заявки") @PathVariable UUID requestId,
            @Valid @RequestBody ExpectedVersionRequest command) {
        return CandidateLinksResponse.from(service.complete(actor, requestId, command.expectedVersion()));
    }

    @PutMapping(value = "/{linkId}/partner-copy", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Подготовить партнёрскую копию CV")
    public CandidateLinksResponse preparePartnerCv(@AuthenticationPrincipal StaffPrincipal actor,
            @PathVariable UUID requestId, @PathVariable UUID linkId, @RequestParam @Min(0) long expectedVersion,
            @RequestPart("file") MultipartFile file) throws IOException {
        return CandidateLinksResponse.from(service.preparePartnerCv(actor, requestId, linkId, expectedVersion,
                file.getOriginalFilename(), file.getContentType(), file.getBytes()));
    }

    @PutMapping("/{linkId}/partner-copy/attached")
    @Operation(summary = "Подготовить партнёрскую копию из прикреплённой версии CV")
    @ApiResponse(responseCode = "409", description = "Заявка изменена или CV уже переданы")
    public CandidateLinksResponse useAttachedCv(@AuthenticationPrincipal StaffPrincipal actor,
            @PathVariable UUID requestId, @PathVariable UUID linkId,
            @Valid @RequestBody ExpectedVersionRequest command) {
        return CandidateLinksResponse.from(service.useAttachedCv(actor, requestId, linkId, command.expectedVersion()));
    }

    @GetMapping("/partner-copies/{copyId}")
    @Operation(summary = "Скачать подготовленную копию")
    public ResponseEntity<byte[]> downloadPartnerCopy(@AuthenticationPrincipal StaffPrincipal actor,
            @PathVariable UUID requestId, @PathVariable UUID copyId) {
        var file = service.downloadPartnerCopy(actor, requestId, copyId);
        return StaffingCvDownload.response(file.fileName(), file.contentType(), file.bytes());
    }

    @DeleteMapping("/{linkId}")
    @Operation(summary = "Убрать кандидата из заявки")
    @ApiResponse(responseCode = "409", description = "Заявка изменена другим запросом")
    public CandidateLinksResponse remove(@AuthenticationPrincipal StaffPrincipal actor,
            @Parameter(description = "ID заявки") @PathVariable UUID requestId,
            @Parameter(description = "ID привязки") @PathVariable UUID linkId,
            @Parameter(description = "Ожидаемая версия заявки") @RequestParam @Min(0) long expectedVersion) {
        return CandidateLinksResponse.from(service.remove(actor, requestId, linkId, expectedVersion));
    }

    @GetMapping("/{linkId}/cv")
    @Operation(summary = "Скачать прикреплённую версию CV")
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal StaffPrincipal actor,
            @Parameter(description = "ID заявки") @PathVariable UUID requestId,
            @Parameter(description = "ID привязки") @PathVariable UUID linkId,
            @Parameter(description = "Открыть PDF в браузере") @RequestParam(defaultValue = "false") boolean preview) {
        var file = service.download(actor, requestId, linkId);
        var type = MediaType.parseMediaType(file.contentType());
        var disposition = (preview && MediaType.APPLICATION_PDF.equals(type)
                ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(file.fileName(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(file.bytes());
    }

    @Schema(description = "Кандидат, выбранная версия CV и ожидаемая версия заявки")
    public record CandidateLinkRequest(@NotNull UUID candidateId, @NotNull UUID cvId,
            @NotNull @Min(0) Long expectedVersion) { }

    @Schema(description = "Ожидаемая версия заявки")
    public record ExpectedVersionRequest(@NotNull @Min(0) Long expectedVersion) { }

    @Schema(description = "Внутренний список кандидатов с актуальной версией заявки")
    public record CandidateLinksResponse(long version, String status, List<CandidateLinkResponse> items) {
        static CandidateLinksResponse from(StaffingCandidateLinkService.Result result) {
            return new CandidateLinksResponse(result.version(), result.status().name(), result.items().stream()
                    .map(item -> new CandidateLinkResponse(item.id(), item.candidateId(), item.code(), item.role(),
                            item.grade(), item.cvId(), item.cvFileName(), item.fullName(), item.skills(), PartnerCopyResponse.from(item.partnerCopy()))).toList());
        }
    }

    @Schema(description = "Кандидат и прикреплённая версия CV")
    public record CandidateLinkResponse(UUID id, UUID candidateId, String code, String role, String grade,
            UUID cvId, String cvFileName, String fullName, List<String> skills, PartnerCopyResponse partnerCopy) { }

    @Schema(description = "Подготовленная для партнёра копия CV")
    public record PartnerCopyResponse(UUID id, String fileName) {
        static PartnerCopyResponse from(StaffingCandidateLinkService.PartnerCopy copy) {
            return copy == null ? null : new PartnerCopyResponse(copy.id(), copy.fileName());
        }
    }
}
