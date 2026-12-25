/*
 * The worker exchanges a bounded inventory and individual records with a provider.
 * A remote ID identifies a record, while the marker identifies its owning claim.
 * The worker checks both and compares the exact name before changing anything.
 * The public API never accepts IDs, markers, zone identifiers or proxy settings.
 * A failed call can mean the provider succeeded and only its reply was lost.
 * Report safe codes and delays. The worker will inspect inventory before retrying.
 */
package org.madethis.platform.dns;

import java.util.List; // The complete inventory fits the installation's small record limit.

interface DnsProvider {
    record Remote(String id, String name, String type, String value, String marker, boolean proxied) {}

    List<Remote> list(); // Fail on incomplete responses or pagination beyond the supported limit.
    void create(Remote record); // The provider assigns a new ID.
    void update(Remote record); // The same ID and owner must already exist.
    void delete(Remote record); // Only after verified management and exact-name checks.

    final class Failure extends RuntimeException {
        final String code; // Never keep the provider body or credential in an exception.
        final boolean transientFailure;
        final long delay;

        Failure(String code, boolean transientFailure, long delay) {
            super(code);
            this.code = code;
            this.transientFailure = transientFailure;
            this.delay = delay; // Retry-After in seconds.
        }
    }
}
