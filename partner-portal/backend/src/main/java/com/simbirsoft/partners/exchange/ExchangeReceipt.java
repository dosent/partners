package com.simbirsoft.partners.exchange;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record ExchangeReceipt(String protocolVersion, UUID receiptId, UUID packageId, Instant createdAt,
        Outcome outcome, List<Entry> results) {

    public enum Status { APPLIED, DUPLICATE, PENDING, STALE, CONFLICT, ERROR }

    public enum Outcome { APPLIED, PARTIAL, REJECTED }

    public record Entry(UUID operationId, String employeeId, long version, Status status,
            Status originalStatus, String code, String message) {
        public Entry {
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(status);
            if (employeeId == null || employeeId.isBlank() || version < 1) {
                throw new IllegalArgumentException("Invalid employee identity or version");
            }
            if ((status == Status.DUPLICATE) != (originalStatus != null) || originalStatus == Status.DUPLICATE) {
                throw new IllegalArgumentException("A duplicate must reference its original result");
            }
        }

        public boolean confirmsApplication() {
            return status == Status.APPLIED || status == Status.DUPLICATE && originalStatus == Status.APPLIED;
        }
    }

    public ExchangeReceipt {
        Objects.requireNonNull(receiptId);
        Objects.requireNonNull(packageId);
        Objects.requireNonNull(createdAt);
        results = List.copyOf(results);
        if (!"1.0".equals(protocolVersion) || outcome != summarize(results)) {
            throw new IllegalArgumentException("Invalid receipt version or outcome");
        }
        var operations = new HashSet<UUID>();
        for (Entry entry : results) {
            if (!operations.add(entry.operationId())) {
                throw new IllegalArgumentException("Duplicate receipt operation");
            }
        }
    }

    public static ExchangeReceipt issue(UUID packageId, Instant createdAt, List<Entry> results) {
        return new ExchangeReceipt("1.0", UUID.randomUUID(), packageId, createdAt, summarize(results), results);
    }

    private static Outcome summarize(List<Entry> results) {
        long applied = results.stream().filter(Entry::confirmsApplication).count();
        if (applied == results.size()) {
            return Outcome.APPLIED;
        }
        boolean pending = results.stream().anyMatch(entry -> entry.status() == Status.PENDING
                || entry.originalStatus() == Status.PENDING);
        return applied > 0 || pending ? Outcome.PARTIAL : Outcome.REJECTED;
    }
}
