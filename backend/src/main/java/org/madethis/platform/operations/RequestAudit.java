/*
 * Generate a fresh server request ID at the start of each HTTP exchange.
 * Return it even when the security chain rejects the request early.
 * Use low-cardinality status and duration for operational investigation.
 * Never log the URL, query, exception, principal, headers or request content.
 * Authentication and private mailbox routes follow the same redaction rule.
 * Keep successful traffic quiet. Only errors and rate limits emit a warning.
 * The elapsed time uses a monotonic clock so clock adjustments are harmless.
 */
package org.madethis.platform.operations;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestAudit extends OncePerRequestFilter {
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(RequestAudit.class);

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain next)
            throws IOException, ServletException {
        String id=UUID.randomUUID().toString(); // Never echo an untrusted correlation ID.
        res.setHeader("X-Request-ID",id);
        long start=System.nanoTime();
        boolean returned=false;
        try {
            next.doFilter(req,res); // Spring owns the response and authorization checks.
            returned=true;
        } finally {
            int status=returned ? res.getStatus() : 500;
            if (status>=500 || status==429) LOG.warn("event=http_failure requestId={} status={} elapsedMs={}",
                    id,status,(System.nanoTime()-start)/1_000_000); // No exception object is passed.
        }
    }
}
