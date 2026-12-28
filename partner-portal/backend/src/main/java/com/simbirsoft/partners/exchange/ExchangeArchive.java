package com.simbirsoft.partners.exchange;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipInputStream;

public final class ExchangeArchive {
    private static final long MAX_BYTES = 100L * 1024 * 1024;
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    private static final int MAX_ENTRIES = 1003;
    private static final Set<String> METADATA = Set.of("manifest.json", "employees.json", "checksums.json");

    private ExchangeArchive() {}

    public record Package(UUID id, JsonNode employees, Map<String, byte[]> attachments) {}

    /** Reads the ZIP payload after the caller has verified the transport envelope. */
    public static Package read(InputStream input, ObjectMapper mapper) throws IOException {
        Map<String, byte[]> files = readEntries(input);
        byte[] manifestBytes = files.remove("manifest.json");
        JsonNode manifest = mapper.readTree(manifestBytes);
        byte[] employeeBytes = files.remove("employees.json");
        JsonNode employees = mapper.readTree(employeeBytes);
        JsonNode checksums = mapper.readTree(files.remove("checksums.json"));
        require(manifest != null && manifest.isObject()
                && "1.0".equals(manifest.path("protocolVersion").asText())
                && "PARTNERS_EXCHANGE".equals(manifest.path("source").asText())
                && "PARTNERS_PORTAL".equals(manifest.path("destination").asText()), "Unsupported manifest");
        require(employees != null && employees.isArray() && employees.size() <= 1000
                && manifest.path("recordCount").isIntegralNumber()
                && employees.size() == manifest.path("recordCount").asInt(), "Invalid record count");
        require(checksums != null && checksums.isObject() && checksums.size() == files.size() + 2,
                "Invalid checksum list");
        requireDigest(checksums, "manifest.json", manifestBytes);
        requireDigest(checksums, "employees.json", employeeBytes);
        for (var entry : files.entrySet()) {
            requireDigest(checksums, entry.getKey(), entry.getValue());
        }
        Set<String> employeesSeen = new HashSet<>();
        Set<UUID> operationsSeen = new HashSet<>();
        Set<String> references = new HashSet<>();
        for (JsonNode employee : employees) {
            String id = employee.path("employeeId").asText();
            require(id.matches("[A-Za-z0-9_-]{1,100}") && employeesSeen.add(id), "Invalid employee identity");
            require(operationsSeen.add(uuid(employee, "operationId")), "Duplicate operation");
            require(employee.path("version").isIntegralNumber()
                    && employee.path("version").canConvertToLong()
                    && employee.path("version").asLong() > 0, "Invalid employee version");
            String operation = employee.path("operation").asText();
            require(Set.of("UPSERT", "DEACTIVATE", "ARCHIVE").contains(operation), "Unsupported operation");
            JsonNode cv = employee.path("payload").path("cv");
            if (!cv.isMissingNode()) {
                String path = cv.path("path").asText();
                byte[] bytes = files.get(path);
                require("UPSERT".equals(operation) && path.startsWith("attachments/" + id + "/")
                        && bytes != null && references.add(path), "Invalid CV reference");
                require(cv.path("size").isIntegralNumber() && cv.path("size").asLong() == bytes.length
                        && digest(bytes).equals(cv.path("sha256").asText()), "Invalid CV checksum or size");
            }
        }
        require(references.equals(files.keySet()), "Unreferenced attachments");
        return new Package(uuid(manifest, "packageId"), employees, Map.copyOf(files));
    }

    private static Map<String, byte[]> readEntries(InputStream input) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        long remaining = MAX_BYTES;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                require(files.size() < MAX_ENTRIES && !entry.isDirectory() && !files.containsKey(name)
                        && (METADATA.contains(name)
                        || name.matches("attachments/[A-Za-z0-9_-]{1,100}/[A-Za-z0-9_-]{1,100}\\.(pdf|docx)")),
                        "Invalid ZIP entry");
                int limit = (int) Math.min(remaining, MAX_FILE_BYTES);
                byte[] bytes = zip.readNBytes(limit + 1);
                require(bytes.length <= limit, "Uncompressed size limit exceeded");
                remaining -= bytes.length;
                files.put(name, bytes);
            }
        }
        require(files.keySet().containsAll(METADATA), "Missing package metadata");
        return files;
    }

    private static UUID uuid(JsonNode node, String field) throws IOException {
        String value = node.path(field).asText();
        try {
            UUID id = UUID.fromString(value);
            require(id.toString().equalsIgnoreCase(value), "Invalid " + field);
            return id;
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid " + field, ex);
        }
    }

    private static void requireDigest(JsonNode checksums, String name, byte[] bytes) throws IOException {
        require(digest(bytes).equals(checksums.path(name).asText()), "Checksum mismatch: " + name);
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static void require(boolean valid, String message) throws IOException {
        if (!valid) {
            throw new IOException(message);
        }
    }
}
