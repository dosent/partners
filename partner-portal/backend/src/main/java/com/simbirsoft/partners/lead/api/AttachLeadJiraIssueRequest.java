package com.simbirsoft.partners.lead.api;

import jakarta.validation.constraints.NotBlank;

public record AttachLeadJiraIssueRequest(@NotBlank String jiraIssueKey) { }
