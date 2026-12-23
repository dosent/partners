package com.simbirsoft.partners.notification.application;

import java.util.UUID;

/** An owner reference and an event key. No business content is copied to the queue. */
public record PartnerEmailEvent(String key, String type, UUID profileId, UUID applicationId,
        Integer revision, String provider, String subject, byte[] previousContact, String locale) {

    public static PartnerEmailEvent profile(String type, UUID source, String transition, UUID profileId) {
        return new PartnerEmailEvent(key(type, source, transition), type, profileId, null, null, null, null, null, null);
    }

    public static PartnerEmailEvent registration(String type, UUID applicationId, int revision) {
        return new PartnerEmailEvent(key(type, applicationId, Integer.toString(revision)), type,
                null, applicationId, revision, null, null, null, null);
    }

    public static PartnerEmailEvent identity(String type, UUID source, String provider, String subject) {
        return new PartnerEmailEvent(key(type, source, ""), type, null, null, null, provider, subject, null, null);
    }

    public static PartnerEmailEvent contact(UUID profileId, String change, byte[] protectedContact, String locale) {
        return new PartnerEmailEvent(key("CONTACT_EMAIL_CHANGED", profileId, change), "CONTACT_EMAIL_CHANGED",
                profileId, null, null, null, null, protectedContact, locale);
    }

    private static String key(String type, UUID source, String transition) {
        return type + ":" + source + ":" + transition;
    }
}
