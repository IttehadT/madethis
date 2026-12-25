/*
 * Route only three machine-to-machine POSTs through this security chain.
 * The dashboard's cookies, OAuth and CSRF never authorize mail ingress.
 * A dedicated high-entropy secret, fixed host and fresh timestamp are required.
 * Compare secret bytes with the JDK constant-time comparison and allow rotation.
 * Disable this entire path by default, including normal local development.
 * Reject ambiguous headers and cap traffic before decoding any mail content.
 * The provider talks HTTPS to the gateway. Spring sees only the private hop.
 */
package org.madethis.platform.mail;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.madethis.platform.config.PublicIdentity;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods=false)
class WorkerSecurity {
    private final String domain;
    private final byte[] current,previous;
    private long minute;
    private int requests;

    WorkerSecurity(Environment env,PublicIdentity site) {
        domain=site.baseDomain();
        boolean enabled="true".equals(env.getProperty("EMAIL_ROUTING_ENABLED"))
                || ("local".equals(env.getProperty("APP_ENV")) && "true".equals(env.getProperty("MAIL_TEST_INGRESS")));
        current=(enabled ? env.getProperty("MAIL_WORKER_SHARED_SECRET","") : "").getBytes(StandardCharsets.UTF_8);
        previous=(enabled ? env.getProperty("MAIL_WORKER_PREVIOUS_SECRET","") : "").getBytes(StandardCharsets.UTF_8);
        if (enabled && current.length<32) throw new IllegalStateException("Missing worker credential");
    }

    @Bean
    @Order(1) // Match before the general browser security chain.
    SecurityFilterChain workerApi(HttpSecurity http) throws Exception {
        return http.securityMatcher("/internal/mail/**")
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable()).csrf(c -> c.disable()) // These requests cannot use cookies.
                .authorizeHttpRequests(r -> r.anyRequest().access((auth,ctx) ->
                        new AuthorizationDecision(allowed(ctx.getRequest())))).build();
    }

    private static String one(HttpServletRequest request,String header) {
        var values=Collections.list(request.getHeaders(header));
        return values.size()==1 ? values.getFirst() : "";
    }

    private synchronized boolean allowed(HttpServletRequest request) {
        long now=System.currentTimeMillis();
        if (minute!=now/60000) { minute=now/60000; requests=0; }
        if (++requests>180 || current.length<32 || !"POST".equals(request.getMethod())
                || !domain.equals(one(request,"Host")) || request.getQueryString()!=null
                || !request.getRequestURI().matches("/internal/mail/(resolve|inbound|forward-status)")) return false;
        for (String header : List.of("Cookie","Origin","Sec-Fetch-Site","Authorization","Forwarded","X-Forwarded-Host")) {
            if (request.getHeader(header)!=null) return false;
        }
        String stamp=one(request,"X-Mail-Time");
        if (!stamp.matches("[0-9]{13}") || Math.abs(now-Long.parseLong(stamp))>60000) return false;
        long length=request.getContentLengthLong();
        if (request.getRequestURI().endsWith("/inbound") ? length>2097152 : length>0 || request.getHeader("Transfer-Encoding")!=null)
            return false;
        byte[] supplied=one(request,"X-Mail-Key").getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(current,supplied) | (previous.length>=32 && MessageDigest.isEqual(previous,supplied));
    }
}
