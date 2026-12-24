package com.simbirsoft.partners.notification.application;

public interface PartnerMailCredentials {
    byte[] protect(String key);
}
