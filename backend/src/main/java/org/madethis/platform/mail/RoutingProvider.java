/*
 * Both implementations list the entire small inventory before writing.
 * A destination is verified by the provider, never by an owner-supplied flag.
 * A rule binds exactly one envelope recipient to our configured Worker.
 * The rule marker identifies a claim after a timeout or process restart.
 * Destinations have no marker in the live API. Keep their exact provider ID.
 * Stop on a partial inventory or ambiguous ownership instead of guessing.
 */
package org.madethis.platform.mail;

import java.util.List;

interface RoutingProvider {
    record Entry(String id, String address, String marker, boolean verified) {
        @Override public String toString() { return "[private route]"; }
    }
    record Snapshot(List<Entry> destinations,List<Entry> rules) {
        Entry find(List<Entry> rows, String address) {
            var found = rows.stream().filter(e -> address.equalsIgnoreCase(e.address())).toList();
            if (found.size()>1) throw new Mailbox.Problem("ROUTE_CONFLICT");
            return found.isEmpty() ? null : found.getFirst();
        }
    }
    Snapshot list();
    String request(String destination); // Return the ID issued for this invitation.
    void create(String recipient,String marker);
    void remove(String id, boolean rule);
    default void simulate(String id) { throw new Mailbox.Problem("UNAVAILABLE"); } // Live adapters cannot self-verify.
}
