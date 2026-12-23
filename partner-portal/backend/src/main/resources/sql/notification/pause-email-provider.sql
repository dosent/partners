UPDATE partner_email_settings
SET provider_paused_until = greatest(provider_paused_until, now() + :delay * interval '1 second')
WHERE id = 1
