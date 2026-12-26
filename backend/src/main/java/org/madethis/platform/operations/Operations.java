/*
 * Query only aggregate operating data for a recently verified administrator.
 * Never include messages, identifiers, provider targets or request bodies.
 * Database controls can close admission without changing deployment settings.
 * Current queue depth and failed or uncertain work trigger visible warnings.
 * A storage warning at eighty percent leaves time to investigate capacity.
 * Use a fixed set of queries, independent of the number of users.
 * The endpoint has no ability to buy capacity or change privileges.
 */
package org.madethis.platform.operations;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class Operations {
    private final JdbcClient db;
    Operations(JdbcClient db) { this.db=db; }

    /** The selected columns map by name to the record components below. */
    record Metrics(long usedBytes,long maxBytes,int queued,int maxQueue,int dnsFailures,int routeFailures,
                   int uncertain,int reports,int deleting,int notices,boolean holdSignup,boolean holdExternal,
                   boolean holdAlias,boolean holdSend,boolean holdMcp) {
        List<String> warnings() {
            var result=new ArrayList<String>();
            if (usedBytes*5>=maxBytes*4) result.add("STORAGE_PRESSURE");
            if (queued>=maxQueue) result.add("QUEUE_FULL");
            if (dnsFailures>0 || routeFailures>0) result.add("PROVIDER_FAILURE");
            if (uncertain>0) result.add("CHECK_DELIVERY");
            if (notices>=80) result.add("NOTICE_BUDGET");
            if (reports>0) result.add("REVIEW_REPORTS");
            if (holdSignup || holdExternal || holdAlias || holdSend || holdMcp) result.add("OPERATOR_HOLD");
            return List.copyOf(result); // Freeze one consistent snapshot.
        }
    }

    Metrics snapshot() {
        return db.sql("""
                SELECT used_bytes,max_bytes,max_queue,hold_signup,hold_external,hold_alias,hold_send,hold_mcp,
                   (SELECT count(*) FROM platform.outbound_mail WHERE state IN ('QUEUED','SUBMITTING')) AS queued,
                   (SELECT count(*) FROM platform.dns_jobs WHERE state='FAILED') AS dns_failures,
                   (SELECT count(*) FROM platform.email_aliases WHERE state='FAILED') AS route_failures,
                   (SELECT count(*) FROM platform.outbound_mail WHERE state='UNCERTAIN') AS uncertain,
                   (SELECT count(*) FROM platform.reports) AS reports,
                   (SELECT count(*) FROM platform.deletions d JOIN platform.users u ON d.owner_id=u.id) AS deleting,
                   (SELECT count(*) FROM platform.account_mail_attempts WHERE attempted_at>=
                       date_trunc('day',now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC') AS notices
                FROM platform.capacity
                """).query(Metrics.class).single(); // Missing controls must fail closed.
    }
}
