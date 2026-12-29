package com.simbirsoft.partners.lead.application;

import com.simbirsoft.partners.lead.domain.Lead;
import com.simbirsoft.partners.lead.domain.LeadMessage;
import com.simbirsoft.partners.lead.domain.LeadStatus;
import com.simbirsoft.partners.lead.domain.LeadStatusEvent;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeadStore {
    Lead save(Lead lead);
    Optional<Lead> findOwned(UUID id, UUID ownerProfileId);
    Optional<Lead> findAny(UUID id);
    void attachJiraIssue(UUID id, String jiraIssueKey);
    Lead changeStatus(UUID id, LeadStatus expectedStatus, LeadStatus nextStatus, String changedBy, Instant changedAt, String jiraIssueKey);
    Page findPage(UUID ownerProfileId, List<LeadStatus> statuses, String query, Instant updatedFrom, Instant updatedTo,
            Instant beforeUpdatedAt, UUID beforeId, int limit);
    long count(UUID ownerProfileId, List<LeadStatus> statuses, String query, Instant updatedFrom, Instant updatedTo);
    List<Lead> findAllOwned(UUID ownerProfileId);
    StaffPage findStaffPage(LeadStatus status, String query, int page, int size);
    List<LeadMessage> publicMessages(UUID leadId);
    List<LeadMessage> allMessages(UUID leadId);
    List<LeadStatusEvent> statusHistory(UUID leadId);
    LeadMessage addMessage(UUID leadId, UUID ownerProfileId, String body, Instant createdAt);
    LeadMessage addStaffMessage(UUID leadId, String username, String body, boolean internal, Instant createdAt);
    record Page(List<Lead> items, boolean hasMore) { }
    record StaffPage(List<Lead> items, long total, int page, int size) { }
}
