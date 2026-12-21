package com.simbirsoft.partners.staffing.infrastructure;

import com.simbirsoft.partners.staffing.application.StaffingCandidateLinkStore;
import com.simbirsoft.partners.staffing.domain.StaffingCandidateLink;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!auth-test")
class JpaStaffingCandidateLinkStore implements StaffingCandidateLinkStore {
    private final StaffingCandidateLinkJpaRepository repository;

    JpaStaffingCandidateLinkStore(StaffingCandidateLinkJpaRepository repository) {
        this.repository = repository;
    }

    @Override public List<StaffingCandidateLink> list(UUID requestId) {
        return repository.findByRequestIdOrderByAddedAtAscIdAsc(requestId).stream()
                .map(StaffingCandidateLinkRecord::toDomain).toList();
    }

    @Override public Optional<StaffingCandidateLink> find(UUID requestId, UUID linkId) {
        return repository.findByRequestIdAndId(requestId, linkId).map(StaffingCandidateLinkRecord::toDomain);
    }

    @Override public boolean containsCandidate(UUID requestId, UUID candidateId) {
        return repository.existsByRequestIdAndCandidateId(requestId, candidateId);
    }

    @Override public void add(StaffingCandidateLink link) {
        repository.saveAndFlush(new StaffingCandidateLinkRecord(link));
    }

    @Override public void remove(StaffingCandidateLink link) {
        repository.deleteById(link.id());
        repository.flush();
    }
}
