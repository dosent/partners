package com.simbirsoft.partners.notification.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.simbirsoft.partners.access.application.PartnerApiKeyService;
import com.simbirsoft.partners.access.application.PortalModeService;
import com.simbirsoft.partners.access.application.StaffAccessService;
import com.simbirsoft.partners.access.application.StaffRole;
import com.simbirsoft.partners.access.infrastructure.SecurityConfiguration;
import com.simbirsoft.partners.access.infrastructure.StaffAuthenticationToken;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.Settings;
import com.simbirsoft.partners.notification.application.PartnerEmailQueue.State;
import com.simbirsoft.partners.notification.application.PartnerEmailService;
import com.simbirsoft.partners.notification.application.PartnerEmailService.Status;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PartnerEmailSettingsController.class)
@Import(SecurityConfiguration.class)
class PartnerEmailSettingsControllerMockMvcTest {
    private static final String PATH = "/api/v1/admin/partner-email-settings";
    private static final String PAYLOAD = """
            {"enabled":true,"senderEmail":"from@example.test","senderName":"Portal","hourlyLimit":100,
            "dailyLimit":500,"expectedVersion":3,"portalUrl":"https://portal.example.test"}
            """;

    @Autowired MockMvc mvc;
    @MockitoBean PortalModeService portalMode;
    @MockitoBean StaffAccessService staffAccess;
    @MockitoBean PartnerApiKeyService apiKeys;
    @MockitoBean PartnerEmailService service;

    @BeforeEach
    void setup() {
        when(portalMode.partnerAccessEnabled()).thenReturn(true);
        when(staffAccess.rolesFor("admin")).thenReturn(Set.of(StaffRole.SYSTEM_ADMIN));
        when(staffAccess.rolesFor("manager")).thenReturn(Set.of(StaffRole.PARTNER_MANAGER));
    }

    @Test
    void requiresSystemAdministratorAndCsrf() throws Exception {
        var admin = authentication(new StaffAuthenticationToken("admin", Set.of(StaffRole.SYSTEM_ADMIN)));
        var manager = authentication(new StaffAuthenticationToken("manager", Set.of(StaffRole.PARTNER_MANAGER)));
        when(service.status()).thenReturn(statusResponse(false));

        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).with(manager)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get(PATH).with(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.senderEmail").value("from@example.test"))
                .andExpect(jsonPath("$.counts.QUEUED").value(2));
        mvc.perform(put(PATH).with(manager).with(csrf()).contentType("application/json").content(PAYLOAD))
                .andExpect(status().isForbidden());
        mvc.perform(put(PATH).with(admin).contentType("application/json").content(PAYLOAD))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectsBeanValidationViolationsBeforeCallingService() throws Exception {
        var admin = authentication(new StaffAuthenticationToken("admin", Set.of(StaffRole.SYSTEM_ADMIN)));
        mvc.perform(put(PATH).with(admin).with(csrf()).secure(true).contentType("application/json")
                        .content(PAYLOAD.replace("\"hourlyLimit\":100", "\"hourlyLimit\":0")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("hourlyLimit"));
        verifyNoInteractions(service);
    }

    @Test
    void keyRequiresHttpsAndPrintableCharacters() throws Exception {
        var admin = authentication(new StaffAuthenticationToken("admin", Set.of(StaffRole.SYSTEM_ADMIN)));
        var withKey = PAYLOAD.replace("}", ",\"smtpBzKey\":\"synthetic-key\"}");

        mvc.perform(put(PATH).with(admin).with(csrf()).contentType("application/json").content(withKey))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SMTP_KEY_HTTPS_REQUIRED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("smtpBzKey"));
        mvc.perform(put(PATH).with(admin).with(csrf()).secure(true).contentType("application/json")
                        .content(PAYLOAD.replace("}", ",\"smtpBzKey\":\"bad key\"}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SMTP_KEY_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("smtpBzKey"));
        verifyNoInteractions(service);
    }

    @Test
    void savesSettingsOverHttpsWithoutReturningTheKey() throws Exception {
        var admin = authentication(new StaffAuthenticationToken("admin", Set.of(StaffRole.SYSTEM_ADMIN)));
        when(service.update(any(), eq("synthetic-key"))).thenReturn(statusResponse(true));

        mvc.perform(put(PATH).with(admin).with(csrf()).secure(true).contentType("application/json")
                        .content(PAYLOAD.replace("}", ",\"smtpBzKey\":\" synthetic-key \"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiKeyConfigured").value(true))
                .andExpect(jsonPath("$.portalUrlConfigured").value(true))
                .andExpect(content().string(not(containsString("synthetic-key"))))
                .andExpect(content().string(not(containsString("smtpBzKey"))));

        var settings = ArgumentCaptor.forClass(Settings.class);
        verify(service).update(settings.capture(), eq("synthetic-key"));
        assertThat(settings.getValue().senderEmail()).isEqualTo("from@example.test");
        assertThat(settings.getValue().portalUrl()).isEqualTo("https://portal.example.test");
        assertThat(settings.getValue().version()).isEqualTo(3);
    }

    private Status statusResponse(boolean keyConfigured) {
        var settings = new Settings(true, "from@example.test", "Portal", 100, 500, 4,
                "https://portal.example.test");
        return new Status(settings, keyConfigured, settings.portalUrl(), Map.of(State.QUEUED, 2L), "ACCEPTED");
    }
}
