UPDATE partner_email_settings
SET enabled = :enabled, sender_email = :from, sender_name = :name, hourly_limit = :hourly,
    daily_limit = :daily, smtp_bz_key_encrypted = COALESCE(:key, smtp_bz_key_encrypted),
    portal_url = NULLIF(COALESCE(:portalUrl, portal_url), ''), version = version + 1
WHERE id = 1 AND version = :version
