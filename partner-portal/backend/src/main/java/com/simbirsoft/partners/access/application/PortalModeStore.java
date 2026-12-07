package com.simbirsoft.partners.access.application;

import java.time.Instant;

public interface PortalModeStore {
    Setting current();

    Setting update(PortalMode mode, long expectedVersion, String actor);

    record Setting(PortalMode mode, long version, String updatedBy, Instant updatedAt) {}
}
