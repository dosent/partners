SELECT count(*) FILTER (WHERE started_at > now() - interval '1 hour') AS hourly, count(*) AS daily
FROM partner_email_attempt WHERE started_at > now() - interval '24 hours'
