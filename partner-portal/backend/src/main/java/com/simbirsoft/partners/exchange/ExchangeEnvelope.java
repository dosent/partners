package com.simbirsoft.partners.exchange;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/** Authenticated encryption envelope. Use separate keys in each exchange direction. */
public final class ExchangeEnvelope {
    private static final byte[] HEADER = {'P', 'E', 'X', 1};
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MAX_PAYLOAD_BYTES = 105 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    public enum Kind { PACKAGE, RECEIPT, SETTINGS }

    private ExchangeEnvelope() {}

    public static byte[] seal(SecretKey key, Kind kind, byte[] payload) throws GeneralSecurityException {
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new GeneralSecurityException("Exchange payload exceeds the size limit");
        }
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        var cipher = cipher(Cipher.ENCRYPT_MODE, key, kind, nonce);
        byte[] ciphertext = cipher.doFinal(payload);
        return ByteBuffer.allocate(HEADER.length + nonce.length + ciphertext.length)
                .put(HEADER).put(nonce).put(ciphertext).array();
    }

    public static byte[] open(SecretKey key, Kind kind, byte[] envelope) throws GeneralSecurityException {
        int overhead = HEADER.length + NONCE_BYTES + TAG_BITS / Byte.SIZE;
        if (envelope.length < overhead || envelope.length > MAX_PAYLOAD_BYTES + overhead
                || !Arrays.equals(HEADER, 0, HEADER.length, envelope, 0, HEADER.length)) {
            throw new GeneralSecurityException("Invalid exchange envelope");
        }
        int offset = HEADER.length + NONCE_BYTES;
        byte[] nonce = Arrays.copyOfRange(envelope, HEADER.length, offset);
        return cipher(Cipher.DECRYPT_MODE, key, kind, nonce)
                .doFinal(envelope, offset, envelope.length - offset);
    }

    private static Cipher cipher(int mode, SecretKey key, Kind kind, byte[] nonce)
            throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(HEADER);
        cipher.updateAAD(new byte[] {(byte) switch (kind) {
            case PACKAGE -> 1;
            case RECEIPT -> 2;
            case SETTINGS -> 3;
        }});
        return cipher;
    }
}
