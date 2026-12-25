/*
 * This is a simulated remote zone, available only on a local installation.
 * It persists independently of the job to reproduce lost replies across restarts.
 * Each call runs outside the application's lease and completion transactions.
 * A unique key catches a second create for an already managed record.
 * The same reconciliation code runs against this adapter and Cloudflare.
 * There is no network client here and therefore no ability to change real DNS.
 */
package org.madethis.platform.dns;

import java.util.List; // Bounded provider snapshot.
import java.util.UUID; // Convert the simulator's opaque record ID.
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty; // Local-only selection.
import org.springframework.jdbc.core.JdbcTemplate; // Independent committed SQL operations.
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="APP_ENV", havingValue="local")
class LocalDnsProvider implements DnsProvider {
    private final JdbcTemplate db;
    private final UUID scope;

    LocalDnsProvider(JdbcTemplate db, DnsStore store) {
        this.db = db;
        scope = store.scope(); // Separate the inventories of different local test domains.
    }

    public List<Remote> list() {
        return db.query("""
                SELECT id,name,type,value,marker FROM platform.simulated_dns WHERE scope=? LIMIT 201
                """, (row,index) -> new Remote(row.getString(1),row.getString(2),row.getString(3),
                row.getString(4),row.getString(5),false),scope); // All simulated records are DNS-only.
    }

    public void create(Remote record) {
        db.update("INSERT INTO platform.simulated_dns(scope,name,type,value,marker) VALUES (?,?,?,?,?)",
                scope,record.name(),record.type(),record.value(),record.marker());
    }

    public void update(Remote record) {
        requireOne(db.update("UPDATE platform.simulated_dns SET value=? WHERE scope=? AND id=? AND marker=?",
                record.value(),scope,UUID.fromString(record.id()),record.marker()));
    }

    public void delete(Remote record) {
        requireOne(db.update("DELETE FROM platform.simulated_dns WHERE scope=? AND id=? AND marker=?",
                scope,UUID.fromString(record.id()),record.marker()));
    }

    private void requireOne(int count) {
        if (count!=1) throw new Failure("DNS_CHANGED",true,1); // Re-read on unexpected concurrent drift.
    }
}
