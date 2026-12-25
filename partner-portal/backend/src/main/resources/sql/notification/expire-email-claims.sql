UPDATE partner_email_outbox
SET state = CASE WHEN EXISTS (
        SELECT 1 FROM partner_email_attempt
        WHERE partner_email_attempt.id = partner_email_outbox.last_attempt
    ) THEN 'UNCERTAIN' ELSE 'QUEUED' END,
    outcome = 'WORKER_INTERRUPTED',
    previous_contact = CASE WHEN EXISTS (
        SELECT 1 FROM partner_email_attempt
        WHERE partner_email_attempt.id = partner_email_outbox.last_attempt
    ) THEN NULL ELSE previous_contact END
WHERE state = 'SENDING' AND due_at <= now()
