package com.simbirsoft.partners.access.infrastructure;

import com.simbirsoft.partners.access.application.PortalMode;
import com.simbirsoft.partners.access.application.PortalModeStore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
@Table(name = "portal_mode_setting")
class PortalModeEntity {
    @Id
    private short id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PortalMode mode;

    @Version
    private long version;

    @Column(length = 120)
    private String updatedBy;

    private Instant updatedAt;

    protected PortalModeEntity() {}

    void change(PortalMode mode, String actor, Instant updatedAt) {
        this.mode = mode;
        this.updatedBy = actor;
        this.updatedAt = updatedAt;
    }

    PortalModeStore.Setting setting() {
        return new PortalModeStore.Setting(mode, version, updatedBy, updatedAt);
    }
}
