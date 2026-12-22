package com.simbirsoft.partners.staffing.application;

import com.simbirsoft.partners.access.application.StaffPrincipal;
import com.simbirsoft.partners.access.application.StaffRoleLookup;
import com.simbirsoft.partners.candidate.application.CandidateService;
import com.simbirsoft.partners.document.application.CandidateCv;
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

    public StaffingCandidateLinkService(StaffingRequestStore requests, StaffingCandidateLinkStore links,
            StaffRoleLookup roles, CandidateService candidates, CandidateCv cvs) {
        this.requests = requests;
        this.links = links;
        this.roles = roles;
        this.candidates = candidates;
        this.cvs = cvs;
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
        links.remove(link);
        return result(actor, saved);
    }

    @Transactional
    public Result complete(StaffPrincipal actor, UUID requestId, long expectedVersion) {
        StaffingRequest request = requireAssignment(actor, requestId);
        requireOpenSelection(request, expectedVersion);
        var current = links.list(requestId);
        if (current.isEmpty() || current.stream().anyMatch(link -> cvs.version(link.candidateId(), link.cvId()).isEmpty())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Selection requires at least one candidate with a checked CV for each link");
        }
        return result(actor, requests.saveAndFlush(request.completeSelection(Instant.now())));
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

        var summaries = candidates.summaries(actor, currentLinks.stream().map(StaffingCandidateLink::candidateId).toList());
        var items = currentLinks.stream().map(link -> {
            var profile = summaries.get(link.candidateId());
            var cv = cvs.version(link.candidateId(), link.cvId()).orElseThrow(() ->
                    new IllegalStateException("Attached CV version does not exist"));
            if (profile == null) throw new IllegalStateException("Linked candidate does not exist");
            return new Item(link.id(), link.candidateId(), profile.code(), profile.role(), profile.grade(),
                    link.cvId(), cv.fileName(), profile.fullName(), profile.skills());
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
        if (request.version() != expectedVersion) {
            throw new OptimisticLockingFailureException("Staffing request was changed");
        }
        if (request.status() != StaffingRequestStatus.NEW) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Selection is already complete");
        }
    }

    public record Result(long version, StaffingRequestStatus status, List<Item> items) { }

    public record Item(UUID id, UUID candidateId, String code, String role, String grade, UUID cvId, String cvFileName, String fullName, List<String> skills) { }
}
