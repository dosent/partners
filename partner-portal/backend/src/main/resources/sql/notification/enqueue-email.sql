INSERT INTO partner_email_outbox (id, event_key, event_type, profile_id, application_id,
    application_revision, owner_provider, owner_subject, previous_contact, locale)
SELECT :id, :key, :type, :profileId, :applicationId, :revision,
    :provider, :subject, :previousContact, :locale
FROM partner_email_settings WHERE id = 1 AND enabled
ON CONFLICT (event_key) DO NOTHING
