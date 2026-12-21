package com.simbirsoft.partners.candidate.infrastructure;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;

interface CandidateProfileJpaRepository extends JpaRepository<CandidateProfileRecord, UUID>,
        JpaSpecificationExecutor<CandidateProfileRecord> {
    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<CandidateProfileRecord> findLockedById(UUID id);
}
