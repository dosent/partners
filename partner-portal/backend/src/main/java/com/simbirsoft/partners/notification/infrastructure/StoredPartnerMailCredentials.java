package com.simbirsoft.partners.notification.infrastructure;

import com.simbirsoft.partners.notification.application.PartnerEmailQueue;
import com.simbirsoft.partners.notification.application.PartnerMailCredentials;
import com.simbirsoft.partners.shared.api.FieldValidationException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
@Profile("!auth-test")
class StoredPartnerMailCredentials implements PartnerMailCredentials {
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final byte[] CONTEXT = "partner-notifications:smtp-bz-key:v1".getBytes(UTF_8);
    private final PartnerEmailQueue queue;
    private final SecretKeySpec encryptionKey;
    private final String fallback;
    private final SecureRandom random = new SecureRandom();

    StoredPartnerMailCredentials(PartnerEmailQueue queue,
            @Value("${partners.notifications.key-encryption-key:}") String encryptionKey,
            @Value("${partners.notifications.smtp-bz-key:}") String fallback) {
        this.queue = queue;
        this.encryptionKey = decode(encryptionKey);
        this.fallback = fallback.strip();
    }

    @Override
    public byte[] protect(String key) {
        if (encryptionKey != null) {
            var nonce = new byte[NONCE_LENGTH];
            random.nextBytes(nonce);
            try {
                byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(key.getBytes(UTF_8));
                return ByteBuffer.allocate(nonce.length + ciphertext.length).put(nonce).put(ciphertext).array();
            } catch (GeneralSecurityException unavailable) {
                // Return the same safe error as for missing encryption configuration.
            }
        }
        throw new FieldValidationException(HttpStatus.SERVICE_UNAVAILABLE, "SMTP_KEY_STORAGE_UNAVAILABLE",
                "smtpBzKey", "SMTP.BZ key storage is unavailable");
    }

    String currentKey() {
        return queue.encryptedKey().map(this::reveal).orElse(fallback);
    }

    private String reveal(byte[] stored) {
        if (encryptionKey == null || stored.length <= NONCE_LENGTH + TAG_BITS / Byte.SIZE) return "";
        var buffer = ByteBuffer.wrap(stored);
        var nonce = new byte[NONCE_LENGTH];
        buffer.get(nonce);
        try {
            return new String(cipher(Cipher.DECRYPT_MODE, nonce)
                    .doFinal(stored, buffer.position(), buffer.remaining()), UTF_8);
        } catch (GeneralSecurityException unreadable) {
            return "";
        }
    }

    private Cipher cipher(int mode, byte[] nonce) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, encryptionKey, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(CONTEXT);
        return cipher;
    }

    private static SecretKeySpec decode(String value) {
        try {
            byte[] decoded = Base64.getDecoder().decode(value.strip());
            return decoded.length == 32 ? new SecretKeySpec(decoded, "AES") : null;
        } catch (IllegalArgumentException invalidBase64) {
            return null;
        }
    }
}
