SELECT id, event_type, profile_id, application_id, application_revision,
       owner_provider, owner_subject, previous_contact, locale, attempts
FROM partner_email_outbox
WHERE state IN ('QUEUED', 'CONFIGURATION') AND due_at <= now()
ORDER BY due_at, created_at, id
LIMIT 1 FOR UPDATE SKIP LOCKED
