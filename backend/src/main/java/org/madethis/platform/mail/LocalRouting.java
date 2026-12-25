/*
 * Pretend to be the routing provider in local mode only.
 * Independent SQL writes let a worker recover after losing a provider response.
 * Each destination starts unverified. The simulator button models the external click.
 * Only a worker rule has an exact recipient and a claim marker.
 * The same service and quota checks run for a real installation.
 * No messages, verification links or network requests leave the machine.
 */
package org.madethis.platform.mail;

import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="APP_ENV",havingValue="local")
class LocalRouting implements RoutingProvider {
    private final JdbcTemplate db;
    LocalRouting(JdbcTemplate db) { this.db = db; }

    private List<Entry> rows(String kind) {
        return db.query("SELECT id,address,marker,verified FROM platform.local_routes WHERE kind=? LIMIT 201",
                (r,i) -> new Entry(r.getString(1),r.getString(2),r.getString(3),r.getBoolean(4)),kind);
    }
    public Snapshot list() { return new Snapshot(rows("DESTINATION"),rows("RULE")); }

    public String request(String address) {
        return db.queryForObject("""
                INSERT INTO platform.local_routes(kind,address,marker) VALUES ('DESTINATION',?,'') RETURNING id::text
                """,String.class,address);
    }
    public void simulate(String id) {
        db.update("UPDATE platform.local_routes SET verified=true WHERE id=? AND kind='DESTINATION'",UUID.fromString(id));
    }
    public void create(String recipient,String marker) {
        db.update("INSERT INTO platform.local_routes(kind,address,marker,verified) VALUES ('RULE',?,?,true)",recipient,marker);
    }
    public void remove(String id,boolean rule) {
        db.update("DELETE FROM platform.local_routes WHERE id=? AND kind=?",UUID.fromString(id),rule ? "RULE" : "DESTINATION");
    }
}
