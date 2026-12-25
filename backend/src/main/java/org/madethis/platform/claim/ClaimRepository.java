/*
 * Keep SQL for the handle registry behind one feature boundary.
 * Spring supplies a JdbcClient linked to the current transaction.
 * Search only needs to know whether one matching record exists.
 * A unique index lets PostgreSQL stop at that record.
 * The query never reads an email address, account ID or profile.
 * A positive result can become stale immediately after this statement.
 * The later claim write makes its own decision under database constraints.
 */
package org.madethis.platform.claim; // Package access keeps SQL behind the service.

import org.springframework.jdbc.core.simple.JdbcClient; // Bind named parameters as data.
import org.springframework.stereotype.Repository; // Register the persistence component.

@Repository // Spring creates the component and supplies its constructor dependencies.
class ClaimRepository {
    private final JdbcClient db; // final keeps the injected client reference stable.

    ClaimRepository(JdbcClient db) {
        this.db = db; // Save the constructor argument for later queries.
    }

    /** All existing records block reuse except an expired hold after successful cleanup. */
    boolean available(String key) {
        // NOT EXISTS yields exactly one boolean. The parameter never becomes part of the SQL text.
        return db.sql("""
                SELECT NOT EXISTS (SELECT 1 FROM platform.handles WHERE handle=:key
                    AND (status <> 'HELD' OR hold_until > statement_timestamp()))
                """).param("key", key).query(Boolean.class).single(); // Decode the one result.
    }
}
