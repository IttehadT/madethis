/*
 * Start the background DNS loop with the backend process.
 * One tick claims one job, keeping pressure on the small database low.
 * The inventory refresh runs on startup and once per minute thereafter.
 * Delays start when a tick finishes so a slow provider cannot stack calls.
 * Tests turn off only the timer and drive the same worker directly.
 * Provider selection and the live switch stay inside the DNS feature.
 */
package org.madethis.platform.dns;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty; // Disable timers during tests.
import org.springframework.scheduling.annotation.EnableScheduling; // Register Spring's timer support.
import org.springframework.scheduling.annotation.Scheduled; // Declare delays in milliseconds.
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name="DNS_SCHEDULE",havingValue="true",matchIfMissing=true)
class DnsSchedule {
    private final DnsWorker worker;
    private final DnsStore store;
    DnsSchedule(DnsWorker worker, DnsStore store) {
        this.worker = worker;
        this.store = store;
    }

    @Scheduled(fixedDelay=86400000)
    void retain() { store.expireAudit(); } // update: Prune suspension decisions daily, including at startup.

    @Scheduled(fixedDelay=60000)
    void inventory() { worker.refresh(); } // Snapshot remains useful for at most five minutes.

    @Scheduled(fixedDelay=2000,initialDelay=1000)
    void tick() { worker.runOne(); } // Expired leases become eligible without manual intervention.
}
