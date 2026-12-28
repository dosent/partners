package com.simbirsoft.partners.exchange;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.SecretKey;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Persists issued packages and validates returned receipts against their original operations. */
public final class ExchangeFileTransfer {
    private final Path directory;
    private final ObjectMapper json;
    private final SecretKey packageKey;
    private final SecretKey receiptKey;

    public ExchangeFileTransfer(Path directory, ObjectMapper json, SecretKey packageKey, SecretKey receiptKey) {
        this.directory = directory;
        this.json = json;
        this.packageKey = packageKey;
        this.receiptKey = receiptKey;
    }

    public record Issued(UUID id, byte[] bytes) {}

    public synchronized Issued issue(JsonNode employees, Map<String, byte[]> attachments, String type)
            throws IOException, GeneralSecurityException {
        if (!"FULL".equals(type) && !"INCREMENTAL".equals(type)) {
            throw new IllegalArgumentException("Invalid package type");
        }
        UUID id = UUID.randomUUID();
        var manifest = json.createObjectNode()
                .put("protocolVersion", "1.0")
                .put("packageId", id.toString())
                .put("source", "PARTNERS_EXCHANGE")
                .put("destination", "PARTNERS_PORTAL")
                .put("createdAt", Instant.now().toString())
                .put("type", type)
                .put("recordCount", employees.size());
        var output = new ByteArrayOutputStream();
        ExchangeArchive.write(output, json, manifest, employees, attachments);
        byte[] sealed = ExchangeEnvelope.seal(packageKey, ExchangeEnvelope.Kind.PACKAGE, output.toByteArray());
        Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(
                PosixFilePermissions.fromString("rwx------")));
        // Keep only identifiers and versions alongside the encrypted archive.
        var index = json.createObjectNode();
        for (JsonNode employee : employees) {
            index.putObject(employee.path("operationId").asText())
                    .put("employeeId", employee.path("employeeId").asText())
                    .put("version", employee.path("version").asLong());
        }
        Files.write(directory.resolve(id + ".pex"), sealed, StandardOpenOption.CREATE_NEW);
        Files.write(directory.resolve(id + ".index.json"), json.writeValueAsBytes(index), StandardOpenOption.CREATE_NEW);
        return new Issued(id, sealed);
    }

    public synchronized ExchangeReceipt accept(byte[] file) throws IOException, GeneralSecurityException {
        byte[] clear = ExchangeEnvelope.open(receiptKey, ExchangeEnvelope.Kind.RECEIPT, file);
        var receipt = json.readValue(clear, ExchangeReceipt.class);
        Path indexFile = directory.resolve(receipt.packageId() + ".index.json");
        if (!Files.isRegularFile(indexFile)) {
            throw new IOException("Receipt references an unknown package");
        }
        JsonNode index = json.readTree(Files.readAllBytes(indexFile));
        if (receipt.results().size() != index.size()) {
            throw new IOException("Receipt does not cover the issued package");
        }
        for (var entry : receipt.results()) {
            JsonNode issued = index.path(entry.operationId().toString());
            if (!entry.employeeId().equals(issued.path("employeeId").asText())
                    || entry.version() != issued.path("version").asLong(-1)) {
                throw new IOException("Receipt operation differs from the issued package");
            }
        }
        Path receiptFile = directory.resolve(receipt.packageId() + "." + receipt.receiptId() + ".receipt.pex");
        if (Files.exists(receiptFile)) {
            byte[] previous = ExchangeEnvelope.open(receiptKey, ExchangeEnvelope.Kind.RECEIPT, Files.readAllBytes(receiptFile));
            if (!java.security.MessageDigest.isEqual(previous, clear)) {
                throw new IOException("Receipt identity reused with different contents");
            }
        } else {
            Files.write(receiptFile, file, StandardOpenOption.CREATE_NEW);
        }
        return receipt;
    }
}
