package com.simbirsoft.partners.staffing.domain;

import java.time.Instant;
import java.util.UUID;

public record StaffingCandidateLink(UUID id, UUID requestId, UUID candidateId, UUID cvId, String addedBy,
        Instant addedAt) { }
