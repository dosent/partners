SELECT enabled, sender_email, sender_name, hourly_limit, daily_limit, version, portal_url,
    provider_paused_until <= now() AS provider_ready
FROM partner_email_settings WHERE id = 1 FOR UPDATE
