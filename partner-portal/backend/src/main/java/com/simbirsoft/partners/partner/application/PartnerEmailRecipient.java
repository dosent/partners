package com.simbirsoft.partners.partner.application;

import com.simbirsoft.partners.partner.infrastructure.PartnerApplicationStore;
import com.simbirsoft.partners.partner.infrastructure.RegistrationDataProtector;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!auth-test")
@Transactional(readOnly = true)
public class PartnerEmailRecipient {
    public record Address(String email, String locale) {}

    private final PartnerProfileStore profiles;
    private final ApprovedPartnerProfileSource registrations;
    private final PartnerProfileContactsProtector contacts;
    private final PartnerApplicationStore applications;
    private final RegistrationDataProtector protector;

    public PartnerEmailRecipient(PartnerProfileStore profiles, ApprovedPartnerProfileSource registrations,
            PartnerProfileContactsProtector contacts, PartnerApplicationStore applications,
            RegistrationDataProtector protector) {
        this.profiles = profiles;
        this.registrations = registrations;
        this.contacts = contacts;
        this.applications = applications;
        this.protector = protector;
    }

    public Optional<Address> profile(UUID profileId, String provider, String subject) {
        var found = profileId == null ? profiles.findByIdentity(provider, subject) : profiles.findById(profileId);
        return found.filter(profile -> profile.emailNotificationsEnabled()).flatMap(profile ->
                profile.encryptedContactOverrides() != null
                        ? Optional.of(new Address(contacts.reveal(profile.encryptedContactOverrides()).email(), profile.locale()))
                        : registrations.findApprovedRegistration(profile).map(data -> new Address(data.email(), profile.locale())));
    }

    public Optional<Address> registration(UUID id, int revision) {
        return applications.findById(id).flatMap(application -> application.getRevisions().stream()
                .filter(value -> value.getRevisionNumber() == revision).findFirst()
                .map(value -> value.toDomain(protector))
                .map(value -> new Address(value.registrationData().email(), value.consent().locale())));
    }

    public Address previous(byte[] protectedContact, String locale) {
        return new Address(contacts.reveal(protectedContact).email(), locale);
    }
}
