package com.simbirsoft.partners.access.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.simbirsoft.partners.access.api.PortalModeController;
import com.simbirsoft.partners.access.application.PortalModeService;
import com.simbirsoft.partners.access.application.StaffPermission;
import com.simbirsoft.partners.shared.api.ApiError;
import com.simbirsoft.partners.shared.api.TraceIdFilter;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpMethod;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

@Configuration
@EnableConfigurationProperties({YandexOAuthProperties.class, LdapProperties.class})
public class SecurityConfiguration {
    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityContextRepository contextRepository,
            ObjectMapper objectMapper, com.simbirsoft.partners.access.application.StaffAccessService staffAccess,
            com.simbirsoft.partners.access.application.PartnerApiKeyService partnerApiKeyService, PortalModeService portalMode)
            throws Exception {
        http
                .securityContext(context -> context.securityContextRepository(contextRepository))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/api/v1/auth/yandex/start", "/api/v1/auth/yandex/callback",
                                "/api/v1/auth/staff/login", "/api/v1/auth/csrf",
                                "/api/v1/public/**", "/v3/api-docs/**", "/swagger-ui/**",
                                "/actuator/health/**", "/actuator/info")
                        .permitAll()
                        .requestMatchers("/api/v1/auth/yandex/session").hasRole("PARTNER")
                        .requestMatchers("/api/v1/partner/api-keys/**").hasAuthority("PARTNER_WEB_SESSION")
                        .requestMatchers("/api/v1/partner/mcp/access").hasAuthority("PARTNER_API_KEY")
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/yandex/logout").hasRole("PARTNER")
                        .requestMatchers("/api/v1/partners/**", "/api/v1/partner/**").hasRole("PARTNER")
                        .requestMatchers("/api/v1/auth/staff/session", "/api/v1/auth/staff/logout").hasRole("STAFF")
                        .requestMatchers(HttpMethod.POST, "/api/v1/partner-applications").hasRole("PARTNER")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/partner-applications/me").hasRole("PARTNER")
                        .requestMatchers("/api/v1/partner-applications/me").hasRole("PARTNER")
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/admin/partner-applications/*/approve",
                                "/api/v1/admin/partner-applications/*/reject",
                                "/api/v1/admin/partner-applications/*/request-changes")
                        .hasAuthority("partner.application.decide")
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/partner-applications/**")
                        .hasAuthority("partner.application.read")
                        .requestMatchers("/api/v1/admin/partner-applications/**")
                        .hasAuthority("partner.application.read")
                        .requestMatchers("/api/v1/admin/candidates/**").hasAuthority("candidate.manage")
                        .requestMatchers("/api/v1/admin/leads/**").hasAuthority("lead.manage")
                        .requestMatchers("/api/v1/admin/staffing-requests/**").hasAuthority("staffing.request.manage")
                        .requestMatchers("/api/v1/admin/registration-content/**").hasAuthority("localization.manage")
                        .requestMatchers("/api/v1/admin/staff-access/**").hasAuthority("staff.access.manage")
                        .requestMatchers(PortalModeController.ADMIN_PATH)
                        .hasAuthority(StaffPermission.PORTAL_MODE_MANAGE.value())
                        .requestMatchers("/api/v1/admin/partner-email-settings")
                        .hasAuthority(StaffPermission.PARTNER_EMAIL_MANAGE.value())
                        .anyRequest().authenticated())
                .addFilterBefore(new StaffAccessRefreshFilter(staffAccess, objectMapper), AuthorizationFilter.class)
                .addFilterBefore(new PartnerApiKeyAuthenticationFilter(partnerApiKeyService, objectMapper), CsrfFilter.class)
                .addFilterBefore(new PartnerPortalModeFilter(portalMode, objectMapper), PartnerApiKeyAuthenticationFilter.class)
                .csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .ignoringRequestMatchers(request -> request.getHeader(PartnerApiKeyAuthenticationFilter.HEADER) != null))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, failure) -> writeSecurityError(
                                response, objectMapper, 401, "UNAUTHORIZED", "Authentication required"))
                        .accessDeniedHandler((request, response, failure) -> writeSecurityError(
                                response, objectMapper, 403, "FORBIDDEN", "Insufficient permission")))
                // OAuth and LDAP choose their redirects explicitly, so anonymous API calls need no saved request.
                .requestCache(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable);
        return http.build();
    }

    static void writeSecurityError(jakarta.servlet.http.HttpServletResponse response, ObjectMapper objectMapper,
            int status, String code, String message) throws java.io.IOException {
        String traceId = response.getHeader(TraceIdFilter.HEADER);
        if (traceId == null) traceId = UUID.randomUUID().toString();
        response.setStatus(status);
        response.setContentType("application/json");
        response.setHeader(TraceIdFilter.HEADER, traceId);
        objectMapper.writeValue(response.getOutputStream(), new ApiError(Instant.now(), status, code, message,
                traceId, List.of()));
    }
}
