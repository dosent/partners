package com.simbirsoft.partners.exchange;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExchangeArchiveTest {
    private static final UUID ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String MANIFEST = """
            {"protocolVersion":"1.0","packageId":"%s","source":"PARTNERS_EXCHANGE",
             "destination":"PARTNERS_PORTAL","recordCount":1}
            """.formatted(ID);
    private static final String EMPLOYEES = """
            [{"operationId":"cb36863d-1a59-416e-9f48-58ee8ec533ad",
              "employeeId":"10042","version":12,"operation":"DEACTIVATE"}]
            """;

    @Test
    void readsDeactivationWithoutCv() throws Exception {
        var result = ExchangeArchive.read(archive(EMPLOYEES), MAPPER);
        assertEquals(ID, result.id());
        assertEquals("DEACTIVATE", result.employees().get(0).get("operation").asText());
        assertEquals(Map.of(), result.attachments());
    }

    @Test
    void rejectsModifiedEmployeePayload() throws Exception {
        var input = archive(EMPLOYEES.replace("DEACTIVATE", "ARCHIVE"));
        assertThrows(IOException.class, () -> ExchangeArchive.read(input, MAPPER));
    }

    @Test
    void writerProducesPackageAcceptedByReader() throws Exception {
        var output = new ByteArrayOutputStream();
        var employees = MAPPER.readTree(EMPLOYEES);
        ExchangeArchive.write(output, MAPPER, MAPPER.readTree(MANIFEST), employees, Map.of());

        var imported = ExchangeArchive.read(new ByteArrayInputStream(output.toByteArray()), MAPPER);

        assertEquals(ID, imported.id());
        assertEquals(employees, imported.employees());
    }

    private static ByteArrayInputStream archive(String payload) throws Exception {
        byte[] manifest = MANIFEST.getBytes(StandardCharsets.UTF_8);
        byte[] employees = payload.getBytes(StandardCharsets.UTF_8);
        byte[] checksums = MAPPER.writeValueAsBytes(Map.of(
                "manifest.json", checksum(manifest),
                "employees.json", checksum(EMPLOYEES.getBytes(StandardCharsets.UTF_8))));
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output)) {
            for (var entry : Map.of("manifest.json", manifest, "employees.json", employees,
                    "checksums.json", checksums).entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return new ByteArrayInputStream(output.toByteArray());
    }

    private static String checksum(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
