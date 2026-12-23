package com.simbirsoft.partners.staffing.application;

import com.simbirsoft.partners.access.application.PartnerPrincipal;
import com.simbirsoft.partners.access.application.StaffPrincipal;
import com.simbirsoft.partners.access.application.StaffRoleLookup;
import com.simbirsoft.partners.document.application.CandidateCv;
import com.simbirsoft.partners.document.application.StaffingDeliveryDocuments;
import com.simbirsoft.partners.staffing.domain.StaffingRequest;
import com.simbirsoft.partners.staffing.domain.StaffingRequestStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("!auth-test")
public class StaffingDeliveryService {
    private final StaffingRequestStore requests;
    private final StaffingRequestService partnerRequests;
    private final StaffingCandidateLinkStore links;
    private final StaffingDeliveryDocuments documents;
    private final CandidateCv internalCv;
    private final StaffRoleLookup roles;

    public StaffingDeliveryService(StaffingRequestStore requests, StaffingRequestService partnerRequests,
            StaffingCandidateLinkStore links, StaffingDeliveryDocuments documents, CandidateCv internalCv,
            StaffRoleLookup roles) {
        this.requests = requests;
        this.partnerRequests = partnerRequests;
        this.links = links;
        this.documents = documents;
        this.internalCv = internalCv;
        this.roles = roles;
    }

    @Transactional(readOnly = true)
    public StaffingRequestStore.StaffPage queue(StaffPrincipal actor, int page, int size) {
        authorize(actor);
        if (page < 0 || size < 1 || size > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page");
        return requests.findDeliveryPage(page, size);
    }

    @Transactional(readOnly = true)
    public Selection selection(StaffPrincipal actor, UUID requestId) {
        return selection(requireSelection(actor, requestId));
    }

    @Transactional
    public Selection prepare(StaffPrincipal actor, UUID requestId, UUID linkId, long expectedVersion,
            String fileName, String contentType, byte[] bytes) {
        return edit(actor, requestId, linkId, expectedVersion,
                id -> documents.prepare(requestId, id, fileName, contentType, bytes));
    }

    @Transactional
    public Selection remove(StaffPrincipal actor, UUID requestId, UUID linkId, long expectedVersion) {
        return edit(actor, requestId, linkId, expectedVersion, id -> documents.remove(requestId, id));
    }

    @Transactional
    public Selection send(StaffPrincipal actor, UUID requestId, long expectedVersion) {
        var request = requireEditable(actor, requestId, expectedVersion);
        Instant now = Instant.now();
        var updated = requests.saveAndFlush(request.markCvSent(now));
        documents.publish(requestId, actor.username(), now);
        return selection(updated);
    }

    @Transactional(readOnly = true)
    public CandidateCv.Download original(StaffPrincipal actor, UUID requestId, UUID linkId) {
        requireSelection(actor, requestId);
        var link = links.find(requestId, linkId).orElseThrow(StaffingDeliveryService::notFound);
        return internalCv.download(link.candidateId(), link.cvId());
    }

    @Transactional(readOnly = true)
    public StaffingDeliveryDocuments.Download prepared(StaffPrincipal actor, UUID requestId, UUID copyId) {
        requireSelection(actor, requestId);
        return documents.download(requestId, copyId, false);
    }

    @Transactional(readOnly = true)
    public List<StaffingDeliveryDocuments.Copy> partnerFiles(PartnerPrincipal partner, UUID requestId) {
        var request = partnerRequests.get(partner, requestId);
        return request.status() == StaffingRequestStatus.CV_SENT
                ? documents.list(requestId).stream().filter(StaffingDeliveryDocuments.Copy::sent).toList() : List.of();
    }

    @Transactional(readOnly = true)
    public StaffingDeliveryDocuments.Download partnerDownload(PartnerPrincipal partner, UUID requestId, UUID copyId) {
        if (partnerRequests.get(partner, requestId).status() != StaffingRequestStatus.CV_SENT) throw notFound();
        return documents.download(requestId, copyId, true);
    }

    @Transactional(readOnly = true)
    public String progress(StaffingRequest request) {
        return switch (request.status()) {
            case CV_SENT -> "CV_SENT";
            case SELECTION_COMPLETED -> "SELECTION_COMPLETED";
            case NEW -> request.assignedResourceManagerUsername() != null || !links.list(request.id()).isEmpty()
                    ? "IN_SELECTION" : "RECEIVED";
        };
    }

    private Selection edit(StaffPrincipal actor, UUID requestId, UUID linkId, long version, Consumer<UUID> mutation) {
        var request = requireEditable(actor, requestId, version);
        links.find(requestId, linkId).orElseThrow(StaffingDeliveryService::notFound);
        var updated = requests.saveAndFlush(request.withCandidateLinksChanged(Instant.now()));
        mutation.accept(linkId);
        return selection(updated);
    }

    private Selection selection(StaffingRequest request) {
        var originals = links.list(request.id()).stream().map(link ->
                new Original(link.id(), internalCv.version(link.candidateId(), link.cvId())
                        .map(CandidateCv.Metadata::fileName).orElse(null))).toList();
        return new Selection(request.version(), request.status(), originals, documents.list(request.id()));
    }

    private StaffingRequest requireEditable(StaffPrincipal actor, UUID id, long version) {
        var request = requireSelection(actor, id);
        if (request.status() != StaffingRequestStatus.SELECTION_COMPLETED || request.version() != version)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Selection changed or CVs already sent");
        return request;
    }

    private StaffingRequest requireSelection(StaffPrincipal actor, UUID id) {
        authorize(actor);
        return requests.findAny(id).filter(request -> request.status() != StaffingRequestStatus.NEW)
                .orElseThrow(StaffingDeliveryService::notFound);
    }

    private void authorize(StaffPrincipal actor) {
        if (actor == null || !roles.hasPermission(actor.username(), "staffing.cv.send"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Presale permission required");
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Selection or CV not found");
    }

    public record Selection(long version, StaffingRequestStatus status, List<Original> originals,
            List<StaffingDeliveryDocuments.Copy> copies) { }
    public record Original(UUID linkId, String fileName) { }
}
