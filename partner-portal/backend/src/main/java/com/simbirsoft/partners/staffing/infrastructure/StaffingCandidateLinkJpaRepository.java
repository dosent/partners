package com.simbirsoft.partners.staffing.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface StaffingCandidateLinkJpaRepository extends JpaRepository<StaffingCandidateLinkRecord, UUID> {
    List<StaffingCandidateLinkRecord> findByRequestIdOrderByAddedAtAscIdAsc(UUID requestId);
    Optional<StaffingCandidateLinkRecord> findByRequestIdAndId(UUID requestId, UUID id);
    boolean existsByRequestIdAndCandidateId(UUID requestId, UUID candidateId);
}
