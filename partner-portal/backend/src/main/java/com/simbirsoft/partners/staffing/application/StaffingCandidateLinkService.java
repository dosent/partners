package com.simbirsoft.partners.staffing.application;

import com.simbirsoft.partners.notification.application.PartnerEmailEvent;
import org.springframework.context.ApplicationEventPublisher;

import com.simbirsoft.partners.access.application.StaffPrincipal;
import com.simbirsoft.partners.access.application.StaffRoleLookup;
import com.simbirsoft.partners.candidate.application.CandidateService;
import com.simbirsoft.partners.document.application.CandidateCv;
import com.simbirsoft.partners.document.application.StaffingDeliveryDocuments;
import com.simbirsoft.partners.staffing.domain.StaffingCandidateLink;
import com.simbirsoft.partners.staffing.domain.StaffingRequest;
import com.simbirsoft.partners.staffing.domain.StaffingRequestStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("!auth-test")
public class StaffingCandidateLinkService {
    private final StaffingRequestStore requests;
    private final StaffingCandidateLinkStore links;
    private final StaffRoleLookup roles;
    private final CandidateService candidates;
    private final CandidateCv cvs;
    private final StaffingDeliveryDocuments documents;
    private final ApplicationEventPublisher events;

    public StaffingCandidateLinkService(StaffingRequestStore requests, StaffingCandidateLinkStore links,
            StaffRoleLookup roles, CandidateService candidates, CandidateCv cvs, StaffingDeliveryDocuments documents, ApplicationEventPublisher events) {
        this.requests = requests;
        this.links = links;
        this.roles = roles;
        this.candidates = candidates;
        this.cvs = cvs;
        this.documents = documents;
        this.events = events;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result list(StaffPrincipal actor, UUID requestId) {
        return result(actor, requireAssignment(actor, requestId));
    }

    @Transactional
    public Result add(StaffPrincipal actor, UUID requestId, UUID candidateId, UUID cvId, long expectedVersion) {
        StaffingRequest request = requireAssignment(actor, requestId);
        requireOpenSelection(request, expectedVersion);
        if (links.containsCandidate(requestId, candidateId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Candidate is already linked");
        }
        candidates.requireAttachableCv(actor, candidateId, cvId);
        Instant now = Instant.now();
        StaffingRequest saved = requests.saveAndFlush(request.withCandidateLinksChanged(now));
        links.add(new StaffingCandidateLink(UUID.randomUUID(), requestId, candidateId, cvId, actor.username(), now));
        return result(actor, saved);
    }

    @Transactional
    public Result remove(StaffPrincipal actor, UUID requestId, UUID linkId, long expectedVersion) {
        StaffingRequest request = requireAssignment(actor, requestId);
        requireOpenSelection(request, expectedVersion);
        StaffingCandidateLink link = requireLink(requestId, linkId);
        StaffingRequest saved = requests.saveAndFlush(request.withCandidateLinksChanged(Instant.now()));
        if (documents.list(requestId).stream().anyMatch(copy -> copy.linkId().equals(linkId))) {
            documents.remove(requestId, linkId);
        }
        links.remove(link);
        return result(actor, saved);
    }

    @Transactional
    public Result complete(StaffPrincipal actor, UUID requestId, long expectedVersion) {
        StaffingRequest request = requireAssignment(actor, requestId);
        requireDeliveryEditable(request, expectedVersion);
        var current = links.list(requestId);
        var preparedLinks = documents.list(requestId).stream().filter(copy -> !copy.sent())
                .map(StaffingDeliveryDocuments.Copy::linkId).collect(java.util.stream.Collectors.toSet());
        if (current.isEmpty() || current.size() != preparedLinks.size()
                || current.stream().anyMatch(link -> !preparedLinks.contains(link.id()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A checked partner CV is required for every candidate");
        }
        Instant now = Instant.now();
        var updated = requests.saveAndFlush(request.markCvSent(now));
        documents.publish(requestId, actor.username(), now);
        events.publishEvent(PartnerEmailEvent.profile("STAFFING_CV_SENT", requestId, "", request.ownerProfileId()));
        return result(actor, updated);
    }

    @Transactional
    public Result preparePartnerCv(StaffPrincipal actor, UUID requestId, UUID linkId, long expectedVersion,
            String fileName, String contentType, byte[] bytes) {
        return preparePartnerCv(actor, requestId, linkId, expectedVersion,
                link -> documents.prepare(requestId, link.id(), fileName, contentType, bytes));
    }

    @Transactional
    public Result useAttachedCv(StaffPrincipal actor, UUID requestId, UUID linkId, long expectedVersion) {
        return preparePartnerCv(actor, requestId, linkId, expectedVersion, link -> {
            var file = cvs.download(link.candidateId(), link.cvId());
            documents.prepare(requestId, link.id(), file.fileName(), file.contentType(), file.bytes());
        });
    }

    private Result preparePartnerCv(StaffPrincipal actor, UUID requestId, UUID linkId, long expectedVersion,
            java.util.function.Consumer<StaffingCandidateLink> prepare) {
        var request = requireAssignment(actor, requestId);
        requireDeliveryEditable(request, expectedVersion);
        var link = requireLink(requestId, linkId);
        var updated = requests.saveAndFlush(request.withCandidateLinksChanged(Instant.now()));
        prepare.accept(link);
        return result(actor, updated);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StaffingDeliveryDocuments.Download downloadPartnerCopy(StaffPrincipal actor, UUID requestId, UUID copyId) {
        requireAssignment(actor, requestId);
        return documents.download(requestId, copyId, false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CandidateCv.Download download(StaffPrincipal actor, UUID requestId, UUID linkId) {
        requireAssignment(actor, requestId);
        StaffingCandidateLink link = requireLink(requestId, linkId);
        return cvs.download(link.candidateId(), link.cvId());
    }

    private Result result(StaffPrincipal actor, StaffingRequest request) {
        List<StaffingCandidateLink> currentLinks = links.list(request.id());
        if (currentLinks.isEmpty()) return new Result(request.version(), request.status(), List.of());

        var copies = documents.list(request.id()).stream().collect(java.util.stream.Collectors.toMap(
                StaffingDeliveryDocuments.Copy::linkId, copy -> copy));
        var summaries = candidates.summaries(actor, currentLinks.stream().map(StaffingCandidateLink::candidateId).toList());
        var items = currentLinks.stream().map(link -> {
            var profile = summaries.get(link.candidateId());
            var cv = cvs.version(link.candidateId(), link.cvId()).orElseThrow(() ->
                    new IllegalStateException("Attached CV version does not exist"));
            if (profile == null) throw new IllegalStateException("Linked candidate does not exist");
            var copy = copies.get(link.id());
            return new Item(link.id(), link.candidateId(), profile.code(), profile.role(), profile.grade(),
                    link.cvId(), cv.fileName(), profile.fullName(), profile.skills(),
                    copy == null ? null : new PartnerCopy(copy.id(), copy.fileName()));
        }).toList();
        return new Result(request.version(), request.status(), items);
    }

    private StaffingRequest requireAssignment(StaffPrincipal actor, UUID requestId) {
        if (actor == null || actor.username() == null || actor.username().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Staff session required");
        }
        if (!roles.hasPermission(actor.username(), "staffing.request.manage")
                || !roles.hasPermission(actor.username(), "candidate.manage")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Staffing and candidate permissions required");
        }
        StaffingRequest request = requests.findAny(requestId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Staffing request not found"));
        if (!actor.username().equals(request.assignedResourceManagerUsername())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Current resource manager required");
        }
        return request;
    }

    private StaffingCandidateLink requireLink(UUID requestId, UUID linkId) {
        return links.find(requestId, linkId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Candidate link not found"));
    }

    private static void requireOpenSelection(StaffingRequest request, long expectedVersion) {
        requireVersion(request, expectedVersion);
        if (request.status() != StaffingRequestStatus.NEW) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Selection is already complete");
        }
    }

    private static void requireDeliveryEditable(StaffingRequest request, long expectedVersion) {
        requireVersion(request, expectedVersion);
        if (request.status() == StaffingRequestStatus.CV_SENT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CVs have already been sent");
        }
    }

    private static void requireVersion(StaffingRequest request, long expectedVersion) {
        if (request.version() != expectedVersion) {
            throw new OptimisticLockingFailureException("Staffing request was changed");
        }
    }

    public record PartnerCopy(UUID id, String fileName) { }

    public record Result(long version, StaffingRequestStatus status, List<Item> items) { }

    public record Item(UUID id, UUID candidateId, String code, String role, String grade, UUID cvId, String cvFileName, String fullName, List<String> skills, PartnerCopy partnerCopy) { }
}
