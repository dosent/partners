package com.simbirsoft.partners.document.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface StaffingDeliveryCopyRepository extends JpaRepository<StaffingDeliveryCopy, UUID> {
    List<StaffingDeliveryCopy> findByRequestIdOrderByCheckedAtAscIdAsc(UUID requestId);
    Optional<StaffingDeliveryCopy> findByRequestIdAndLinkId(UUID requestId, UUID linkId);
    Optional<StaffingDeliveryCopy> findByRequestIdAndId(UUID requestId, UUID id);
}
