INSERT INTO partner_email_attempt (id)
SELECT :attempt FROM partner_email_outbox
WHERE id = :id AND last_attempt = :attempt AND state = 'SENDING' AND due_at > clock_timestamp()
ON CONFLICT (id) DO NOTHING
