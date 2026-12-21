package com.simbirsoft.partners.staffing.application;

import com.simbirsoft.partners.staffing.domain.StaffingCandidateLink;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StaffingCandidateLinkStore {
    List<StaffingCandidateLink> list(UUID requestId);
    Optional<StaffingCandidateLink> find(UUID requestId, UUID linkId);
    boolean containsCandidate(UUID requestId, UUID candidateId);
    void add(StaffingCandidateLink link);
    void remove(StaffingCandidateLink link);
}
