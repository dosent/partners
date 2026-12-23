package com.simbirsoft.partners.document.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface StaffingDeliveryDocuments {
    record Copy(UUID id, UUID linkId, String fileName, boolean sent) { }
    record Download(String fileName, String contentType, byte[] bytes) { }

    List<Copy> list(UUID requestId);
    void prepare(UUID requestId, UUID linkId, String fileName, String contentType, byte[] bytes);
    void remove(UUID requestId, UUID linkId);
    void publish(UUID requestId, String actor, Instant now);
    Download download(UUID requestId, UUID copyId, boolean sentOnly);
}
