package com.simbirsoft.partners.access.infrastructure;

import com.simbirsoft.partners.access.application.PortalMode;
import com.simbirsoft.partners.access.application.PortalModeStore;
import java.time.Instant;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Repository;

@Repository
class JpaPortalModeStore implements PortalModeStore {
    private static final short SETTING_ID = 1;
    private final PortalModeRepository repository;

    JpaPortalModeStore(PortalModeRepository repository) {
        this.repository = repository;
    }

    @Override
    public Setting current() {
        return load().setting();
    }

    @Override
    public Setting update(PortalMode mode, long expectedVersion, String actor) {
        PortalModeEntity entity = load();
        if (entity.setting().version() != expectedVersion) {
            throw new OptimisticLockingFailureException("The portal mode setting has changed");
        }
        entity.change(mode, actor, Instant.now());
        return repository.saveAndFlush(entity).setting();
    }

    private PortalModeEntity load() {
        return repository.findById(SETTING_ID)
                .orElseThrow(() -> new DataRetrievalFailureException("Portal mode setting is missing"));
    }
}
