package com.simbirsoft.partners.notification.infrastructure;

import com.simbirsoft.partners.notification.application.PartnerEmailEvent;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue;
import com.simbirsoft.partners.shared.persistence.QueryHelper;
import com.simbirsoft.partners.shared.persistence.SqlQuery;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Profile("!auth-test")
public class JdbcPartnerEmailQueue implements PartnerEmailQueue {
    private static final Logger LOG = LoggerFactory.getLogger(JdbcPartnerEmailQueue.class);

    private enum Query implements SqlQuery {
        ENQUEUE_EMAIL, EMAIL_SETTINGS, LOCK_EMAIL_SETTINGS, UPDATE_EMAIL_SETTINGS, EMAIL_PROVIDER_KEY, EMAIL_STATE_COUNTS,
        EXPIRE_EMAIL_CLAIMS, PRUNE_EMAIL_ATTEMPTS, EMAIL_QUOTA, NEXT_EMAIL, CLAIM_EMAIL,
        RESERVE_EMAIL_ATTEMPT, FINISH_EMAIL, PAUSE_EMAIL_PROVIDER, LAST_EMAIL_OUTCOME;
        public String resourcePath() {
            return "sql/notification/" + name().toLowerCase(java.util.Locale.ROOT).replace('_', '-') + ".sql";
        }
    }

    private record LockedSettings(Settings settings, boolean providerReady) {}
    private record Quota(long hourly, long daily) {}
    private final QueryHelper queries;

    public JdbcPartnerEmailQueue(QueryHelper queries) { this.queries = queries; }

    @Override public Settings settings() {
        return queries.query(Query.EMAIL_SETTINGS, parameters(), (row, n) -> readSettings(row)).getFirst();
    }

    @Override public boolean update(Settings settings, byte[] encryptedKey) {
        return queries.update(Query.UPDATE_EMAIL_SETTINGS, parameters()
                .addValue("enabled", settings.enabled()).addValue("from", settings.senderEmail())
                .addValue("name", settings.senderName()).addValue("hourly", settings.hourlyLimit())
                .addValue("key", encryptedKey, java.sql.Types.BINARY)
                .addValue("portalUrl", settings.portalUrl(), java.sql.Types.VARCHAR)
                .addValue("daily", settings.dailyLimit()).addValue("version", settings.version())) == 1;
    }

    @Override public Optional<byte[]> encryptedKey() {
        return Optional.ofNullable(queries.query(Query.EMAIL_PROVIDER_KEY, parameters(),
                (row, n) -> row.getBytes(1)).getFirst());
    }

    @Override public Map<State, Long> counts() {
        var result = new EnumMap<State, Long>(State.class);
        queries.query(Query.EMAIL_STATE_COUNTS, parameters(), (row, n) ->
                result.put(State.valueOf(row.getString("state")), row.getLong("total")));
        return result;
    }

    @Override public Optional<String> lastOutcome() {
        return queries.query(Query.LAST_EMAIL_OUTCOME, parameters(), (row, n) -> row.getString(1)).stream().findFirst();
    }

    @Override public void enqueue(PartnerEmailEvent event) {
        queries.update(Query.ENQUEUE_EMAIL, parameters().addValue("id", UUID.randomUUID())
                .addValue("key", event.key()).addValue("type", event.type())
                .addValue("profileId", event.profileId()).addValue("applicationId", event.applicationId())
                .addValue("revision", event.revision()).addValue("provider", event.provider())
                .addValue("subject", event.subject()).addValue("previousContact", event.previousContact(), java.sql.Types.BINARY)
                .addValue("locale", event.locale()));
    }

    @Override @Transactional
    public Optional<Claim> claim() {
        LockedSettings locked = lockSettings();
        int expired = queries.update(Query.EXPIRE_EMAIL_CLAIMS, parameters());
        if (expired > 0) {
            LOG.info("[FIX] Expired {} interrupted partner email claim(s); reserved attempts stay UNCERTAIN, unreserved return to QUEUED",
                    expired);
        }
        queries.update(Query.PRUNE_EMAIL_ATTEMPTS, parameters());
        if (!canSend(locked)) return Optional.empty();
        var claim = queries.query(Query.NEXT_EMAIL, parameters(), this::readClaim).stream().findFirst();
        claim.ifPresent(value -> queries.update(Query.CLAIM_EMAIL, claimParameters(value)));
        return claim;
    }

    @Override @Transactional
    public Optional<Settings> reserve(Claim claim) {
        LockedSettings locked = lockSettings();
        if (!canSend(locked)) return Optional.empty();
        int reserved = queries.update(Query.RESERVE_EMAIL_ATTEMPT, claimParameters(claim));
        return reserved == 1 ? Optional.of(locked.settings()) : Optional.empty();
    }

    @Override public void finish(Claim claim, State state, String outcome, boolean attempted, Duration delay) {
        queries.update(Query.FINISH_EMAIL, claimParameters(claim).addValue("state", state.name())
                .addValue("outcome", outcome).addValue("attempted", attempted ? 1 : 0)
                .addValue("delay", delay.toSeconds())
                .addValue("terminal", state != State.QUEUED && state != State.CONFIGURATION));
    }

    @Override @Transactional
    public void rateLimited(Claim claim, Duration delay) {
        queries.update(Query.PAUSE_EMAIL_PROVIDER, parameters().addValue("delay", delay.toSeconds()));
        finish(claim, State.QUEUED, "RATE_LIMITED", false, delay);
    }

    private LockedSettings lockSettings() {
        return queries.query(Query.LOCK_EMAIL_SETTINGS, parameters(), (row, n) ->
                new LockedSettings(readSettings(row), row.getBoolean("provider_ready"))).getFirst();
    }

    private boolean canSend(LockedSettings locked) {
        var settings = locked.settings();
        if (!settings.enabled() || !locked.providerReady()) return false;
        Quota quota = queries.query(Query.EMAIL_QUOTA, parameters(), (row, n) ->
                new Quota(row.getLong("hourly"), row.getLong("daily"))).getFirst();
        return quota.hourly() < settings.hourlyLimit() && quota.daily() < settings.dailyLimit();
    }

    private static Settings readSettings(ResultSet row) throws SQLException {
        return new Settings(row.getBoolean("enabled"), row.getString("sender_email"), row.getString("sender_name"),
                row.getInt("hourly_limit"), row.getInt("daily_limit"), row.getLong("version"), row.getString("portal_url"));
    }

    private Claim readClaim(ResultSet row, int n) throws SQLException {
        var event = new PartnerEmailEvent(null, row.getString("event_type"), row.getObject("profile_id", UUID.class),
                row.getObject("application_id", UUID.class), row.getObject("application_revision", Integer.class),
                row.getString("owner_provider"), row.getString("owner_subject"), row.getBytes("previous_contact"),
                row.getString("locale"));
        return new Claim(row.getObject("id", UUID.class), UUID.randomUUID(), event, row.getInt("attempts"));
    }

    private static MapSqlParameterSource claimParameters(Claim claim) {
        return parameters().addValue("id", claim.id()).addValue("attempt", claim.attempt());
    }

    private static MapSqlParameterSource parameters() { return new MapSqlParameterSource(); }
}
