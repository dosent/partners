package com.simbirsoft.partners.exchange;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.KeyGenerator;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExchangeFileTransferTest {
    @TempDir Path directory;

    @Test
    void matchesReturnedReceiptToIssuedOperations() throws Exception {
        var json = new ObjectMapper().findAndRegisterModules();
        var generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        var packageKey = generator.generateKey();
        var receiptKey = generator.generateKey();
        var transfer = new ExchangeFileTransfer(directory, json, packageKey, receiptKey);
        UUID operation = UUID.randomUUID();
        var employees = json.createArrayNode();
        employees.addObject().put("operationId", operation.toString()).put("employeeId", "10")
                .put("operation", "DEACTIVATE").put("version", 1);
        var issued = transfer.issue(employees, Map.of(), "INCREMENTAL");
        var zip = ExchangeEnvelope.open(packageKey, ExchangeEnvelope.Kind.PACKAGE, issued.bytes());
        var read = ExchangeArchive.read(new ByteArrayInputStream(zip), json);
        assertEquals(issued.id(), read.id());
        assertEquals(employees, read.employees());

        var entry = new ExchangeReceipt.Entry(operation, "10", 1, ExchangeReceipt.Status.APPLIED, null, null, null);
        var receipt = ExchangeReceipt.issue(read.id(), Instant.now(), List.of(entry));
        byte[] sealed = ExchangeEnvelope.seal(receiptKey, ExchangeEnvelope.Kind.RECEIPT, json.writeValueAsBytes(receipt));
        assertEquals(receipt, transfer.accept(sealed));
        assertEquals(receipt, transfer.accept(sealed));

        var wrong = ExchangeReceipt.issue(read.id(), Instant.now(), List.of(
                new ExchangeReceipt.Entry(operation, "10", 2, ExchangeReceipt.Status.APPLIED, null, null, null)));
        byte[] invalid = ExchangeEnvelope.seal(receiptKey, ExchangeEnvelope.Kind.RECEIPT, json.writeValueAsBytes(wrong));
        assertThrows(IOException.class, () -> transfer.accept(invalid));
    }
}
