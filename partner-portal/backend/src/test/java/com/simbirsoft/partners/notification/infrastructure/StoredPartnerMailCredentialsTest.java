package com.simbirsoft.partners.notification.infrastructure;

import com.simbirsoft.partners.notification.application.PartnerEmailQueue;
import com.simbirsoft.partners.shared.api.FieldValidationException;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StoredPartnerMailCredentialsTest {
    private static final String ENCRYPTION_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private final PartnerEmailQueue queue = mock(PartnerEmailQueue.class);

    @Test
    void readsTheLatestKeyAndUsesTheFallbackOnlyWhenNothingWasStored() {
        var credentials = new StoredPartnerMailCredentials(queue, ENCRYPTION_KEY, "e2e-fallback");
        when(queue.encryptedKey()).thenReturn(Optional.empty());
        assertThat(credentials.currentKey()).isEqualTo("e2e-fallback");

        byte[] first = credentials.protect("synthetic-original");
        byte[] next = credentials.protect("synthetic-replacement");
        when(queue.encryptedKey()).thenReturn(Optional.of(first), Optional.of(next));
        assertThat(credentials.currentKey()).isEqualTo("synthetic-original");
        assertThat(credentials.currentKey()).isEqualTo("synthetic-replacement");
    }

    @Test
    void rejectsWritesWithoutEncryptionAndDoesNotUseTheFallbackWhenTheStoredKeyIsUnreadable() {
        var configured = new StoredPartnerMailCredentials(queue, ENCRYPTION_KEY, "");
        var unconfigured = new StoredPartnerMailCredentials(queue, "", "e2e-fallback");
        when(queue.encryptedKey()).thenReturn(Optional.of(configured.protect("synthetic-key")));
        assertThat(unconfigured.currentKey()).isEmpty();
        assertThatThrownBy(() -> unconfigured.protect("synthetic-key"))
                .isInstanceOf(FieldValidationException.class)
                .extracting(failure -> ((FieldValidationException) failure).getCode())
                .isEqualTo("SMTP_KEY_STORAGE_UNAVAILABLE");
    }
}
