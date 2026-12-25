/*
 * Reconciliation means comparing the owner's request with a fresh provider read.
 * Never infer absence from a timeout. Start every attempt by reading the zone.
 * Only modify exact owner names carrying the claim marker and known record type.
 * Remove obsolete records first so a replacement fits the reserved capacity.
 * A second complete read must match the intent before applying the revision.
 * The queue opens short transactions around the calls. Network work stays outside.
 * A periodic inventory check also accounts for records created by the operator.
 */
package org.madethis.platform.dns;

import java.util.*; // Bounded inventory, per-claim counts and provider IDs.
import org.madethis.platform.config.PublicIdentity; // Derive the owner names for this installation.
import org.madethis.platform.dns.DnsProvider.*; // Provider-neutral record and failure types.
import org.springframework.core.env.Environment; // Optional lower operator cap.
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper; // Rebuild typed intent and observations after restart.

@Service
class DnsWorker {
    private final DnsStore store;
    private final DnsQueue queue;
    private final DnsProvider provider;
    private final String domain;
    private final ObjectMapper json;
    private final int limit;
    static final String MARK = "site-dns:"; // Marker plus immutable claim ID survives a lost create response.
    private static final Set<String> TYPES = Set.of("A","AAAA","CNAME","TXT");

    DnsWorker(DnsStore store, DnsQueue queue, DnsProvider provider, PublicIdentity site,
              ObjectMapper json, Environment env) {
        this.store = store;
        this.queue = queue;
        this.provider = provider;
        this.domain = site.baseDomain();
        this.json = json;
        limit = env.getProperty("DNS_ZONE_LIMIT",Integer.class,200);
        if (limit<1 || limit>200) throw new IllegalArgumentException("Invalid DNS zone limit");
    }

    /** Stop new allocations immediately on incomplete or inconsistent inventory. */
    void refresh() {
        if (!store.enabled()) return;
        try {
            store.inventory(capacity(provider.list()));
        } catch (RuntimeException unavailable) {
            store.inventory(0); // A later successful refresh will reopen admission.
        }
    }

    private void checkZone(List<Remote> zone) {
        // update: Live inventory must include this installation's apex and wildcard before any mutation.
        if (zone.size()>200 || (!store.local() && (zone.stream().noneMatch(row -> row.name().equals(domain))
                || zone.stream().noneMatch(row -> row.name().equals("*."+domain))))) throw conflict();
    }

    private int capacity(List<Remote> zone) {
        checkZone(zone);
        var available = new HashMap<String,DnsStore.Allocation>();
        var unique = new HashSet<String>();
        int total = 0;
        for (var item : store.allocations()) {
            available.put(MARK+item.id(),item);
            total += item.reserved(); // Includes previously observed records and pending changes exactly once.
        }
        int foreign = 0;
        var counts = new HashMap<String,Integer>();
        for (var row : zone) {
            if (!row.marker().startsWith(MARK)) {
                foreign++; // Root, wildcard, mail and unrelated operator records.
                continue;
            }
            var claim = available.get(row.marker());
            if (claim==null || !managed(row,claim.handle()+"."+domain)
                    || counts.merge(row.marker(),1,Integer::sum)>claim.reserved()
                    || !unique.add(row.marker()+"/"+row.type())) throw conflict();
        }
        int cap = Math.min(150,limit-foreign-25); // Reserve headroom for the operator.
        return total>cap ? 0 : Math.max(0,cap);
    }

    private static boolean managed(Remote row, String name) {
        return TYPES.contains(row.type()) && row.name().equals(DnsPolicy.name(name,row.type())) && !row.proxied();
    }

    private static Failure conflict() { return new Failure("DNS_CONFLICT",false,0); }

    /** Run one bounded job. The scheduler and deterministic tests call this same entry point. */
    void runOne() {
        queue.take().ifPresent(work -> {
            try {
                reconcile(work);
            } catch (Failure issue) {
                queue.failed(work,issue.code,issue.transientFailure,issue.delay);
            } catch (RuntimeException uncertain) {
                queue.failed(work,"DNS_UNCERTAIN",true,2); // A fresh inventory must precede a retry.
            }
        });
    }

    private void reconcile(DnsQueue.Work work) {
        String name = work.handle()+"."+domain;
        String marker = MARK+work.handleId();
        var wanted = new LinkedHashMap<String,DnsPolicy.Entry>();
        if (work.action().equals("EXTERNAL")) {
            var target = json.readValue(work.target(),DnsPolicy.Target.class);
            for (var entry : DnsPolicy.records(work.handle(),domain,target)) wanted.put(entry.type(),entry);
        }
        var before = provider.list();
        checkZone(before); // Do not infer successful removal from a different or empty production zone.
        if (!wanted.isEmpty()) {
            if (capacity(before)==0) throw new Failure("DNS_CAPACITY",false,0);
            // Reject aliases back to a platform address even if it is publicly routable.
            for (var row : before) {
                if (row.marker().startsWith(MARK) || !wanted.containsKey(row.type())) continue;
                if (Set.of("A","AAAA").contains(row.type()) && address(row).equals(wanted.get(row.type()).value()))
                    throw new Failure("PROTECTED_ADDRESS",false,0);
            }
        }
        var actual = scoped(before,name,marker);
        // Never adopt an operator's replacement just because it reused a type and owner name.
        for (var saved : json.readValue(work.observed(),DnsQueue.Seen[].class)) {
            var row = actual.get(saved.type());
            if (row!=null && !saved.id().equals(row.id())) throw conflict();
        }
        for (var row : actual.values()) {
            if (!wanted.containsKey(row.type())) {
                fence(work);
                provider.delete(row); // Free incompatible aliases or address slots first.
            }
        }
        for (var entry : wanted.values()) {
            var row = actual.get(entry.type());
            if (row!=null && address(row).equals(entry.value())) continue; // Includes a previously lost create reply.
            fence(work);
            var next = new Remote(row==null ? null : row.id(),entry.name(),entry.type(),entry.value(),marker,false);
            if (row==null) provider.create(next);
            else provider.update(next); // Update in place so the observed identity remains stable.
        }
        var readback = provider.list(); // A successful HTTP response alone proves very little.
        checkZone(readback);
        var after = scoped(readback,name,marker);
        var matched = new ArrayList<DnsQueue.Seen>();
        if (after.size()!=wanted.size()) throw new Failure("DNS_PARTIAL",true,2);
        for (var entry : wanted.values()) {
            var row = after.get(entry.type());
            if (row==null || !address(row).equals(entry.value())) throw new Failure("DNS_PARTIAL",true,2);
            matched.add(new DnsQueue.Seen(row.id(),row.type(),entry.value()));
        }
        queue.verified(work,matched); // Also verifies zero records for withdrawals.
    }

    private static String address(Remote row) {
        // Provider IPv6 can be compressed. Compare canonical values without resolving a name.
        if (!row.type().equals("AAAA")) return row.value();
        try { return DnsPolicy.address(row.value(),true); }
        catch (IllegalArgumentException invalid) { throw conflict(); }
    }

    private void fence(DnsQueue.Work work) {
        if (!queue.current(work)) throw new Failure("DNS_CHANGED",true,1);
    }

    private Map<String,Remote> scoped(List<Remote> zone, String name, String marker) {
        var result = new LinkedHashMap<String,Remote>();
        for (var row : zone) {
            boolean exact = row.name().equals(name) || row.name().equals(DnsPolicy.name(name,"TXT"));
            if (!exact && !marker.equals(row.marker())) continue; // Ignore unrelated rows outside this scope.
            if (!marker.equals(row.marker()) || !managed(row,name) || result.put(row.type(),row)!=null)
                throw conflict(); // Foreign record, unexpected owner, proxy or duplicate requires human review.
        }
        return result;
    }
}
