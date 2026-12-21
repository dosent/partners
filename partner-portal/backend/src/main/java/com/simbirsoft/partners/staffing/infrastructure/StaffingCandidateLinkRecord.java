package com.simbirsoft.partners.staffing.infrastructure;

import com.simbirsoft.partners.staffing.domain.StaffingCandidateLink;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "staffing_request_candidate")
class StaffingCandidateLinkRecord {
    @Id private UUID id;
    @Column(name = "request_id", nullable = false) private UUID requestId;
    @Column(name = "candidate_id", nullable = false) private UUID candidateId;
    @Column(name = "cv_id", nullable = false) private UUID cvId;
    @Column(name = "added_by", nullable = false, length = 255) private String addedBy;
    @Column(name = "added_at", nullable = false) private Instant addedAt;

    protected StaffingCandidateLinkRecord() { }

    StaffingCandidateLinkRecord(StaffingCandidateLink link) {
        id = link.id();
        requestId = link.requestId();
        candidateId = link.candidateId();
        cvId = link.cvId();
        addedBy = link.addedBy();
        addedAt = link.addedAt();
    }

    StaffingCandidateLink toDomain() {
        return new StaffingCandidateLink(id, requestId, candidateId, cvId, addedBy, addedAt);
    }
}
