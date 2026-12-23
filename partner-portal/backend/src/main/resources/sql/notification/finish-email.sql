UPDATE partner_email_outbox
SET state = :state, outcome = :outcome, attempts = attempts + :attempted,
    due_at = now() + :delay * interval '1 second',
    previous_contact = CASE WHEN :terminal THEN NULL ELSE previous_contact END
WHERE id = :id AND last_attempt = :attempt AND state = 'SENDING'
