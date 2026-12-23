UPDATE partner_email_outbox SET state = 'SENDING', last_attempt = :attempt,
    due_at = now() + interval '2 minutes'
WHERE id = :id
