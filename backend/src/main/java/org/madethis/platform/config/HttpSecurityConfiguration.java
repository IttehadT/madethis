package org.madethis.platform.config;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** Deny new endpoints by default. There is no production login or MCP transport in Phase 0. */
@Configuration(proxyBeanMethods = false)
class HttpSecurityConfiguration {
    @Bean
    SecurityFilterChain application(HttpSecurity http, PublicIdentity identity, Environment settings)
            throws Exception {
        boolean local = "local".equals(settings.getRequiredProperty("APP_ENV"));
        return http
                .authorizeHttpRequests(routes -> routes
                        // Only a local probe can reach health. Nginx also blocks this entire prefix.
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness")
                        .access((auth, context) -> new AuthorizationDecision(
                                "127.0.0.1".equals(context.getRequest().getRemoteAddr())))
                        .requestMatchers(HttpMethod.GET, "/api/v1/config", Installation.LOGO_PATH)
                        .access((auth, context) -> new AuthorizationDecision(
                                allowedHost(context.getRequest(), identity.baseDomain(), local)))
                        .anyRequest().denyAll())
                .build();
    }

    /** Nginx preserves the original Host and strips forwarding headers. Do not trust client overrides. */
    private static boolean allowedHost(HttpServletRequest request, String domain, boolean local) {
        String host = request.getHeader("Host");
        if (host == null || request.getHeader("Forwarded") != null || request.getHeader("X-Forwarded-Host") != null) {
            return false;
        }
        if (local) {
            return host.equals(domain + ":8080") || host.equals("127.0.0.1:8080")
                    || host.equals("localhost:8080") || host.equals("127.0.0.1:4200")
                    || host.equals("localhost:4200");
        }
        return host.equals(domain) || host.equals(domain + ":443");
    }
}
