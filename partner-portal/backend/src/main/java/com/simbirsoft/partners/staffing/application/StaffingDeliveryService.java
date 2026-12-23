package com.simbirsoft.partners.staffing.application;

import com.simbirsoft.partners.access.application.PartnerPrincipal;
import com.simbirsoft.partners.document.application.StaffingDeliveryDocuments;
import com.simbirsoft.partners.staffing.domain.StaffingRequest;
import com.simbirsoft.partners.staffing.domain.StaffingRequestStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("!auth-test")
public class StaffingDeliveryService {
    private final StaffingRequestService partnerRequests;
    private final StaffingCandidateLinkStore links;
    private final StaffingDeliveryDocuments documents;

    public StaffingDeliveryService(StaffingRequestService partnerRequests, StaffingCandidateLinkStore links,
            StaffingDeliveryDocuments documents) {
        this.partnerRequests = partnerRequests;
        this.links = links;
        this.documents = documents;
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

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Selection or CV not found");
    }
}
