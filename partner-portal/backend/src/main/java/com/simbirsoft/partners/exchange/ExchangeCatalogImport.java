package com.simbirsoft.partners.exchange;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.simbirsoft.partners.access.application.StaffPrincipal;
import com.simbirsoft.partners.access.application.StaffRoleLookup;
import com.simbirsoft.partners.candidate.application.CandidateCommand;
import com.simbirsoft.partners.candidate.application.CandidateDetails;
import com.simbirsoft.partners.candidate.application.CandidateService;
import com.simbirsoft.partners.candidate.domain.CandidateAvailability;
import com.simbirsoft.partners.shared.api.FieldValidationException;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.simbirsoft.partners.exchange.ExchangeReceipt.Status.*;

@Service
@Profile("!auth-test")
public class ExchangeCatalogImport {
    private final CandidateService candidates;
    private final StaffRoleLookup roles;
    private final JdbcTemplate database;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;

    public ExchangeCatalogImport(CandidateService candidates, StaffRoleLookup roles, JdbcTemplate database,
            PlatformTransactionManager transactions, ObjectMapper json) {
        this.candidates = candidates;
        this.roles = roles;
        this.database = database;
        this.transaction = new TransactionTemplate(transactions);
        this.json = json;
    }

    /** Applies a package after archive and envelope validation. */
    public ExchangeReceipt apply(StaffPrincipal actor, ExchangeArchive.Package data) {
        if (actor == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (!roles.hasPermission(actor.username(), "candidate.manage")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var results = new ArrayList<ExchangeReceipt.Entry>();
        for (JsonNode row : data.employees()) {
            try {
                results.add(transaction.execute(status -> applyRow(actor, row, data)));
            } catch (FieldValidationException | IllegalArgumentException rejected) {
                results.add(entry(row, PENDING, "INVALID_PROFILE"));
            } catch (ResponseStatusException rejected) {
                results.add(entry(row, rejected.getStatusCode().value() == 409 ? CONFLICT : ERROR,
                        "CATALOG_" + rejected.getStatusCode().value()));
            }
        }
        return ExchangeReceipt.issue(data.id(), Instant.now(), results);
    }

    private ExchangeReceipt.Entry applyRow(StaffPrincipal actor, JsonNode row, ExchangeArchive.Package data) {
        String employee = row.path("employeeId").asText();
        UUID operation = UUID.fromString(row.path("operationId").asText());
        // Lock by operation as well as by employee to serialize replays with conflicting identities.
        database.query("SELECT pg_advisory_xact_lock(?)", rs -> {}, operation.getMostSignificantBits());
        database.update("INSERT INTO candidate_exchange_employee(employee_id) VALUES (?) ON CONFLICT DO NOTHING", employee);
        var state = database.queryForObject("""
                SELECT candidate_id, applied_version FROM candidate_exchange_employee
                WHERE employee_id = ? FOR UPDATE
                """, (rs, i) -> new State(rs.getObject(1, UUID.class), rs.getLong(2)), employee);
        var old = database.query("""
                SELECT fingerprint, result FROM candidate_exchange_operation WHERE operation_id = ?
                """, (rs, i) -> new Saved(rs.getString(1), rs.getString(2)), operation);
        String fingerprint = ExchangeArchive.digest(row.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (!old.isEmpty()) {
            if (!old.getFirst().fingerprint().equals(fingerprint)) {
                return entry(row, CONFLICT, "OPERATION_ID_REUSED");
            }
            var saved = decode(old.getFirst().result());
            return new ExchangeReceipt.Entry(operation, employee, saved.version(), DUPLICATE,
                    saved.status(), saved.code(), saved.message());
        }
        var result = change(actor, row, data, state);
        if (result.status() != PENDING && result.status() != ERROR) {
            database.update("""
                    INSERT INTO candidate_exchange_operation(operation_id, employee_id, fingerprint, result)
                    VALUES (?, ?, ?, ?)
                    """, operation, employee, fingerprint, encode(result));
        }
        return result;
    }

    private ExchangeReceipt.Entry change(StaffPrincipal actor, JsonNode row,
            ExchangeArchive.Package data, State state) {
        long version = row.path("version").asLong();
        if (version < state.version()) return entry(row, STALE, "OLD_VERSION");
        if (version == state.version()) return entry(row, CONFLICT, "VERSION_ALREADY_APPLIED");
        String operation = row.path("operation").asText();
        boolean upsert = "UPSERT".equals(operation);
        JsonNode base = row.path("baseVersion");
        boolean partial = !base.isMissingNode() && !base.isNull();
        if (upsert && partial && (!base.isIntegralNumber() || base.asLong() != state.version()
                || state.candidateId() == null)) {
            return entry(row, CONFLICT, "FULL_SNAPSHOT_REQUIRED");
        }
        CandidateDetails current = state.candidateId() == null ? null : candidates.get(actor, state.candidateId());
        UUID candidate = state.candidateId();
        if (upsert) {
            JsonNode payload = row.path("payload");
            JsonNode cv = payload.path("cv");
            if (!partial && cv.isMissingNode()) return entry(row, PENDING, "CV_REQUIRED");
            var availability = partial ? current.profile().availability() : CandidateAvailability.AVAILABLE;
            var command = command(row, payload, partial ? current : null, availability);
            if (current == null) {
                candidate = candidates.create(actor, UUID.fromString(row.path("operationId").asText()), command,
                        cv.path("fileName").asText(), cv.path("contentType").asText(),
                        data.attachments().get(cv.path("path").asText())).profile().id();
            } else {
                var updated = candidates.update(actor, candidate, current.profile().version(), command);
                if (!cv.isMissingNode()) {
                    candidates.replaceCv(actor, candidate, updated.profile().version(), cv.path("fileName").asText(),
                            cv.path("contentType").asText(), data.attachments().get(cv.path("path").asText()));
                }
            }
        } else if (current != null) {
            var command = command(row, json.createObjectNode(), current, CandidateAvailability.UNAVAILABLE);
            candidates.update(actor, candidate, current.profile().version(), command);
        }
        database.update("""
                UPDATE candidate_exchange_employee SET candidate_id = ?, applied_version = ?,
                last_operation = ?, archived = ? WHERE employee_id = ?
                """, candidate, version, UUID.fromString(row.path("operationId").asText()),
                "ARCHIVE".equals(operation), row.path("employeeId").asText());
        return entry(row, APPLIED, null);
    }

    private CandidateCommand command(JsonNode row, JsonNode payload, CandidateDetails previous,
            CandidateAvailability fallback) {
        var p = previous == null ? null : previous.profile();
        var rate = previous == null ? null : previous.hourlyRate();
        JsonNode newRate = payload.path("hourlyRate");
        JsonNode skillsNode = payload.path("skills");
        List<String> skills = skillsNode.isMissingNode() ? (p == null ? List.of() : p.skills())
                : json.convertValue(skillsNode, json.getTypeFactory().constructCollectionType(List.class, String.class));
        return new CandidateCommand(
                payload.path("role").asText(p == null ? null : p.role()),
                payload.path("grade").asText(p == null ? null : p.grade()), skills,
                payload.path("experienceMonths").asInt(p == null ? -1 : p.experienceMonths()),
                payload.path("description").asText(p == null ? null : p.description()),
                CandidateAvailability.valueOf(payload.path("availability").asText(fallback.name())),
                row.path("jiraKey").asText(p == null ? null : p.externalKey()),
                newRate.isMissingNode() && rate != null ? rate.amount() : new BigDecimal(newRate.path("amount").asText()),
                newRate.path("currency").asText(rate == null ? null : rate.currency()),
                payload.path("fullName").asText(p == null ? null : p.fullName()));
    }

    private ExchangeReceipt.Entry entry(JsonNode row, ExchangeReceipt.Status status, String code) {
        return new ExchangeReceipt.Entry(UUID.fromString(row.path("operationId").asText()),
                row.path("employeeId").asText(), row.path("version").asLong(), status, null, code, null);
    }

    private String encode(ExchangeReceipt.Entry entry) {
        try {
            return json.writeValueAsString(entry);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private ExchangeReceipt.Entry decode(String result) {
        try {
            return json.readValue(result, ExchangeReceipt.Entry.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private record State(UUID candidateId, long version) {}
    private record Saved(String fingerprint, String result) {}
}
