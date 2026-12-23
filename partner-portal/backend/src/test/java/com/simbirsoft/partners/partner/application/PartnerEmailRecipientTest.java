package com.simbirsoft.partners.partner.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import com.simbirsoft.partners.partner.domain.PartnerProfile;
import com.simbirsoft.partners.partner.infrastructure.PartnerApplicationStore;
import com.simbirsoft.partners.partner.infrastructure.RegistrationDataProtector;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PartnerEmailRecipientTest {
    @Test
    void exactOwnerReferenceSelectsItsOwnContactAndRespectsOptOut() {
        var profiles = mock(PartnerProfileStore.class);
        var contacts = mock(PartnerProfileContactsProtector.class);
        var registered = mock(ApprovedPartnerProfileSource.class);
        var resolver = new PartnerEmailRecipient(profiles, registered, contacts,
                mock(PartnerApplicationStore.class), mock(RegistrationDataProtector.class));
        var enabled = PartnerProfile.approved("YANDEX", "first", UUID.randomUUID(), 1, Instant.EPOCH, "KZ")
                .withSettings(new byte[]{1}, "KZ", true, false, Instant.EPOCH);
        var disabled = PartnerProfile.approved("YANDEX", "second", UUID.randomUUID(), 1, Instant.EPOCH)
                .withSettings(new byte[]{2}, "RU", false, false, Instant.EPOCH);
        when(profiles.findById(enabled.id())).thenReturn(Optional.of(enabled));
        when(profiles.findById(disabled.id())).thenReturn(Optional.of(disabled));
        when(contacts.reveal(new byte[]{1})).thenReturn(new PartnerProfileContactsProtector.ProfileContacts(
                "First", "first@example.test", ""));
        when(profiles.findByIdentity("YANDEX", "first")).thenReturn(Optional.of(enabled));
        assertThat(resolver.profile(disabled.id(), null, null)).isEmpty();
        assertThat(resolver.profile(enabled.id(), null, null)).contains(
                new PartnerEmailRecipient.Address("first@example.test", "KZ"));
        assertThat(resolver.profile(null, "YANDEX", "first")).contains(
                new PartnerEmailRecipient.Address("first@example.test", "KZ"));
        verify(contacts, never()).reveal(new byte[]{2});
        verifyNoInteractions(registered);
    }
}
