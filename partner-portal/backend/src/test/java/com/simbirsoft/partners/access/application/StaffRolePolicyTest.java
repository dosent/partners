package com.simbirsoft.partners.access.application;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Set;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

class StaffRolePolicyTest {
    @Test
    void systemAdministratorCanManageLeadStatus() {
        assertThat(StaffRolePolicy.permissions(Set.of(StaffRole.SYSTEM_ADMIN)))
                .contains(StaffPermission.LEAD_MANAGE);
    }

    @Test
    void onlySystemAdministratorCanManagePartnerEmail() {
        var otherRoles = EnumSet.allOf(StaffRole.class);
        otherRoles.remove(StaffRole.SYSTEM_ADMIN);
        assertThat(StaffRolePolicy.permissions(otherRoles)).doesNotContain(StaffPermission.PARTNER_EMAIL_MANAGE);
        assertThat(StaffRolePolicy.permissions(Set.of(StaffRole.SYSTEM_ADMIN)))
                .contains(StaffPermission.PARTNER_EMAIL_MANAGE);
    }

    @Test
    void unrelatedBusinessRolesDoNotGainLeadManagement() {
        assertThat(StaffRolePolicy.permissions(Set.of(StaffRole.RESOURCE_MANAGER)))
                .doesNotContain(StaffPermission.LEAD_MANAGE);
    }
}
