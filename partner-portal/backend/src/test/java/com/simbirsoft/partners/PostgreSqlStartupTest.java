package com.simbirsoft.partners;

import com.simbirsoft.partners.access.application.StaffRole;
import com.simbirsoft.partners.access.infrastructure.StaffAuthenticationToken;
import com.simbirsoft.partners.shared.persistence.QueryHelper;
import com.simbirsoft.partners.shared.persistence.SqlQuery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.Set;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PostgreSqlStartupTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    QueryHelper queryHelper;

    @Test
    void appliesBaselineChangelogOnCleanPostgreSql() {
        Integer applied = queryHelper.queryForObject(TestQuery.COUNT_BASELINE_CHANGESETS,
                new MapSqlParameterSource("id", "000-initial-schema"), Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void executesRegisteredSqlWithNamedParameters() {
        Integer value = queryHelper.queryForObject(TestQuery.SELECT_VALUE,
                new MapSqlParameterSource("value", 42), Integer.class);
        assertThat(value).isEqualTo(42);
    }

    @Autowired
    MockMvc mvc;

    @Test
    void savesPortalModeInPostgreSqlAndAppliesItToPartnerRoutes() throws Exception {
        String publicMode = "/api/v1/public/portal-mode";
        String adminMode = "/api/v1/admin/portal-mode";
        String partnerSession = "/api/v1/auth/yandex/session";
        var admin = authentication(new StaffAuthenticationToken("ivan.neshin", Set.of(StaffRole.SYSTEM_ADMIN)));

        mvc.perform(get(publicMode)).andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("LANDING"));
        mvc.perform(get(partnerSession)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PARTNER_ACCESS_DISABLED"));
        mvc.perform(put(adminMode).with(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"mode":"PORTAL","expectedVersion":0}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.updatedBy").value("ivan.neshin"));
        mvc.perform(get(publicMode)).andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("PORTAL"));
        mvc.perform(get(partnerSession)).andExpect(status().isUnauthorized());
        mvc.perform(put(adminMode).with(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"mode":"LANDING","expectedVersion":0}
                                """))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        mvc.perform(get(publicMode)).andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("PORTAL"));
    }

    private enum TestQuery implements SqlQuery {
        SELECT_VALUE("sql/partner/select-value.sql"),
        COUNT_BASELINE_CHANGESETS("sql/partner/count-baseline-changesets.sql");

        private final String resourcePath;

        TestQuery(String resourcePath) {
            this.resourcePath = resourcePath;
        }

        @Override
        public String resourcePath() {
            return resourcePath;
        }
    }
}
