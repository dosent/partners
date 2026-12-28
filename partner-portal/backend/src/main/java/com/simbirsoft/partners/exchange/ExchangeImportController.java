package com.simbirsoft.partners.exchange;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.simbirsoft.partners.access.application.StaffPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

@RestController
@Profile("!auth-test")
@ConditionalOnProperty(name = "partners.exchange.file.enabled", havingValue = "true")
@RequestMapping("/api/v1/admin/candidates/exchange")
public class ExchangeImportController {
    private static final int MAX_FILE_BYTES = 106 * 1024 * 1024;
    private final ExchangeCatalogImport importer;
    private final ObjectMapper json;
    private final SecretKey incoming;
    private final SecretKey outgoing;

    public ExchangeImportController(ExchangeCatalogImport importer, ObjectMapper json,
            @Value("${partners.exchange.file.incoming-key}") String incoming,
            @Value("${partners.exchange.file.outgoing-key}") String outgoing) {
        this.importer = importer;
        this.json = json;
        this.incoming = key(incoming);
        this.outgoing = key(outgoing);
        if (MessageDigest.isEqual(this.incoming.getEncoded(), this.outgoing.getEncoded())) {
            throw new IllegalArgumentException("Package and receipt keys must differ");
        }
    }

    @PostMapping(value = "/packages", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE,
            produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<byte[]> upload(@AuthenticationPrincipal StaffPrincipal actor, HttpServletRequest request)
            throws IOException, GeneralSecurityException {
        if (actor == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (request.getContentLengthLong() > MAX_FILE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        byte[] file = request.getInputStream().readNBytes(MAX_FILE_BYTES + 1);
        if (file.length > MAX_FILE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        ExchangeArchive.Package data;
        try {
            byte[] zip = ExchangeEnvelope.open(incoming, ExchangeEnvelope.Kind.PACKAGE, file);
            data = ExchangeArchive.read(new ByteArrayInputStream(zip), json);
        } catch (IOException | GeneralSecurityException rejected) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Invalid exchange package");
        }
        var result = importer.apply(actor, data);
        byte[] receipt = ExchangeEnvelope.seal(outgoing, ExchangeEnvelope.Kind.RECEIPT,
                json.writeValueAsBytes(result));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("receipt-" + data.id() + ".pex").build().toString())
                .body(receipt);
    }

    private static SecretKey key(String value) {
        byte[] bytes = Base64.getDecoder().decode(value);
        if (bytes.length != 32) {
            throw new IllegalArgumentException("Exchange key must contain 32 bytes");
        }
        return new SecretKeySpec(bytes, "AES");
    }
}
