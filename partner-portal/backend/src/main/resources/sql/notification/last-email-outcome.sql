SELECT outcome FROM partner_email_outbox WHERE outcome IS NOT NULL AND outcome <> 'SUPPRESSED'
ORDER BY due_at DESC LIMIT 1
