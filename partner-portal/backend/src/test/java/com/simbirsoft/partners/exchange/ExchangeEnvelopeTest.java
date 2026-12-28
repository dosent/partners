package com.simbirsoft.partners.exchange;

import org.junit.jupiter.api.Test;

import javax.crypto.KeyGenerator;
import java.security.GeneralSecurityException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExchangeEnvelopeTest {
    @Test
    void authenticatesPayloadAndItsKind() throws Exception {
        var generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        var key = generator.generateKey();
        byte[] payload = {1, 2, 3};
        byte[] envelope = ExchangeEnvelope.seal(key, ExchangeEnvelope.Kind.PACKAGE, payload);

        assertArrayEquals(payload, ExchangeEnvelope.open(key, ExchangeEnvelope.Kind.PACKAGE, envelope));
        assertThrows(GeneralSecurityException.class,
                () -> ExchangeEnvelope.open(key, ExchangeEnvelope.Kind.RECEIPT, envelope));
        envelope[envelope.length - 1] ^= 1;
        assertThrows(GeneralSecurityException.class,
                () -> ExchangeEnvelope.open(key, ExchangeEnvelope.Kind.PACKAGE, envelope));
    }
}
