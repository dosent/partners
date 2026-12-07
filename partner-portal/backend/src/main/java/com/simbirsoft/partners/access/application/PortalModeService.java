package com.simbirsoft.partners.access.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PortalModeService {
    private final PortalModeStore store;

    public PortalModeService(PortalModeStore store) {
        this.store = store;
    }

    @Transactional(readOnly = true)
    public PortalModeStore.Setting current() {
        return store.current();
    }

    @Transactional(readOnly = true)
    public boolean partnerAccessEnabled() {
        return store.current().mode() == PortalMode.PORTAL;
    }

    @Transactional
    public PortalModeStore.Setting update(PortalMode mode, long expectedVersion, String actor) {
        return store.update(mode, expectedVersion, actor);
    }
}
