package com.simbirsoft.partners.access.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.simbirsoft.partners.access.application.PortalModeService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.dao.DataAccessException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.transaction.TransactionException;

final class PartnerPortalModeFilter extends OncePerRequestFilter {
    private static final RequestMatcher PARTNER_ROUTES = partnerRoutes();

    private final PortalModeService portalMode;
    private final ObjectMapper objectMapper;

    PartnerPortalModeFilter(PortalModeService portalMode, ObjectMapper objectMapper) {
        this.portalMode = portalMode;
        this.objectMapper = objectMapper;
    }

    private static RequestMatcher partnerRoutes() {
        var matchers = PathPatternRequestMatcher.withDefaults();
        return new OrRequestMatcher(
                matchers.matcher("/api/v1/auth/yandex/start"),
                matchers.matcher("/api/v1/auth/yandex/callback"),
                matchers.matcher("/api/v1/auth/yandex/session"),
                matchers.matcher("/api/v1/partner/**"),
                matchers.matcher("/api/v1/partners/**"),
                matchers.matcher("/api/v1/partner-applications/**"));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !PARTNER_ROUTES.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean enabled;
        try {
            enabled = portalMode.partnerAccessEnabled();
        } catch (DataAccessException | TransactionException failure) {
            SecurityConfiguration.writeSecurityError(response, objectMapper, 503,
                    "PORTAL_MODE_UNAVAILABLE", "Portal mode is temporarily unavailable");
            return;
        }

        if (!enabled) {
            SecurityConfiguration.writeSecurityError(response, objectMapper, 403,
                    "PARTNER_ACCESS_DISABLED", "Partner access is temporarily disabled");
            return;
        }
        chain.doFilter(request, response);
    }
}
