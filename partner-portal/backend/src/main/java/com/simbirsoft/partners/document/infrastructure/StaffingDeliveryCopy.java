package com.simbirsoft.partners.document.infrastructure;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "staffing_delivery_copy")
class StaffingDeliveryCopy {
    @Id UUID id;
    @Column(name = "request_id") UUID requestId;
    @Column(name = "link_id") UUID linkId;
    @Column(name = "file_name") String fileName;
    @Column(name = "content_type") String contentType;
    @Column(name = "object_key") String objectKey;
    @Column(name = "size_bytes") long sizeBytes;
    String checksum;
    @Column(name = "checked_at") Instant checkedAt;
    @Column(name = "sent_by") String sentBy;
    @Column(name = "sent_at") Instant sentAt;
}
