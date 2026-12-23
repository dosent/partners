UPDATE partner_email_outbox
SET state = 'UNCERTAIN', outcome = 'WORKER_INTERRUPTED', previous_contact = NULL
WHERE state = 'SENDING' AND due_at <= now()
