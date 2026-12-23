DELETE FROM partner_email_attempt WHERE started_at <= now() - interval '24 hours'
