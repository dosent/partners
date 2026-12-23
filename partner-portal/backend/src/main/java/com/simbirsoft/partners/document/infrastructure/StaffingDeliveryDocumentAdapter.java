package com.simbirsoft.partners.document.infrastructure;

import com.simbirsoft.partners.document.application.DocumentValidationService;
import com.simbirsoft.partners.document.application.ObjectStorage;
import com.simbirsoft.partners.document.application.StaffingDeliveryDocuments;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

@Component
@Profile("!auth-test")
class StaffingDeliveryDocumentAdapter implements StaffingDeliveryDocuments {
    private final DocumentValidationService validation;
    private final ObjectStorage storage;
    private final StaffingDeliveryCopyRepository copies;

    StaffingDeliveryDocumentAdapter(DocumentValidationService validation, ObjectStorage storage,
            StaffingDeliveryCopyRepository copies) {
        this.validation = validation;
        this.storage = storage;
        this.copies = copies;
    }

    @Override public List<Copy> list(UUID requestId) {
        return copies.findByRequestIdOrderByCheckedAtAscIdAsc(requestId).stream()
                .map(copy -> new Copy(copy.id, copy.linkId, copy.fileName, copy.sentAt != null)).toList();
    }

    @Override public void prepare(UUID requestId, UUID linkId, String fileName, String type, byte[] bytes) {
        var document = validation.prepare(fileName, type, bytes);
        var copy = copies.findByRequestIdAndLinkId(requestId, linkId).orElseGet(StaffingDeliveryCopy::new);
        var previousKey = copy.objectKey;
        if (copy.id == null) copy.id = UUID.randomUUID();
        String key = "staffing-deliveries/" + requestId + "/" + UUID.randomUUID();
        try { storage.put(key, document.bytes(), document.contentType()); }
        catch (RuntimeException failure) { throw unavailable(); }
        cleanup(previousKey, key);
        copy.requestId = requestId;
        copy.linkId = linkId;
        copy.fileName = document.fileName();
        copy.contentType = document.contentType();
        copy.objectKey = key;
        copy.sizeBytes = bytes.length;
        copy.checksum = document.sha256();
        copy.checkedAt = Instant.now();
        copies.save(copy);
    }

    @Override public void remove(UUID requestId, UUID linkId) {
        var copy = copies.findByRequestIdAndLinkId(requestId, linkId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Prepared CV not found"));
        copies.delete(copy);
        cleanup(copy.objectKey, null);
    }

    @Override public void publish(UUID requestId, String actor, Instant now) {
        var batch = copies.findByRequestIdOrderByCheckedAtAscIdAsc(requestId);
        if (batch.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Prepare a CV before sending");
        for (var copy : batch) {
            copy.sentBy = actor;
            copy.sentAt = now;
        }
    }

    @Override public Download download(UUID requestId, UUID copyId, boolean sentOnly) {
        var copy = copies.findByRequestIdAndId(requestId, copyId)
                .filter(row -> !sentOnly || row.sentAt != null).orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.NOT_FOUND, "CV not found"));
        try { return new Download(copy.fileName, copy.contentType, storage.get(copy.objectKey)); }
        catch (RuntimeException failure) { throw unavailable(); }
    }

    private void cleanup(String previousKey, String newKey) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { delete(previousKey); }
            @Override public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) delete(newKey);
            }
        });
    }

    private void delete(String key) {
        if (key == null) return;
        try { storage.delete(key); } catch (RuntimeException ignored) { }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "CV storage is unavailable");
    }
}
