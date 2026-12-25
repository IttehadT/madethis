/*
 * Run DNS changes through Spring against a disposable PostgreSQL database.
 * Each example owns its users and claims. Delete only those rows afterwards.
 * Real browser grants exercise the same owner locks used for account changes.
 * MockMvc verifies the session preview contract without an HTTP server.
 * Independent transactions race to take a deliberately tiny last slot.
 * Later worker examples control time by updating only their own deadlines.
 * No test requires real DNS, an API key or an external resolver.
 */
package org.madethis.platform.dns;

import static org.assertj.core.api.Assertions.*; // Check committed outcomes and exceptions.
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*; // Random test identities and fixture collection.
import java.util.concurrent.*; // Release two independent database callers together.
import org.junit.jupiter.api.*; // Setup, checks and cleanup.
import org.madethis.platform.PostgresIntegrationTest; // Shared isolated database.
import org.madethis.platform.auth.AccountSessions.Member; // Grant and account identifiers.
import org.springframework.beans.factory.annotation.Autowired; // Inject the real service beans.
import org.springframework.jdbc.core.JdbcTemplate; // Verify results independently.
import org.springframework.mock.web.MockHttpSession; // Persist one browser's preview.
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc; // Exercise the security filters.

class DnsFlowTest extends PostgresIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired DnsStore store;
    @Autowired DnsService dns;
    @Autowired MockMvc mvc;
    @Autowired tools.jackson.databind.ObjectMapper json; // Use the application's JSON settings.
    private final List<Member> owners = new ArrayList<>(); // Track only this test's data.
    private final List<UUID> ids = new ArrayList<>();
    private static final String PATH = "/api/v1/me/domain";
    private static final String HOST = "profiles.test:8080";
    private static final DnsService.Choice EXTERNAL = new DnsService.Choice("EXTERNAL",
            new DnsPolicy.Target("pages.github.io", null, null, null));

    @BeforeEach
    void budget() { store.inventory(150); } // Establish a fresh simulated inventory.

    Member member() {
        UUID owner = UUID.randomUUID();
        db.update("INSERT INTO platform.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",
                owner,owner+"@example.test"); // Synthetic verified user.
        UUID grant = db.queryForObject("""
                INSERT INTO platform.access_grants(user_id,kind,method) VALUES (?,'BROWSER','password') RETURNING id
                """, UUID.class,owner);
        Member member = new Member(owner,grant);
        owners.add(member);
        ids.add(db.queryForObject("INSERT INTO platform.handles(user_id,handle) VALUES (?,?) RETURNING id",
                UUID.class,owner,"dns-"+owner.toString().substring(0,12))); // A new claim starts at revision 1.
        return member;
    }

    @AfterEach
    void remove() {
        for (UUID id : ids) {
            db.update("DELETE FROM platform.simulated_dns WHERE marker=?",DnsWorker.MARK+id); // Independent provider rows.
            db.update("DELETE FROM platform.dns_jobs WHERE handle_id=?",id); // Respect foreign key order.
            db.update("DELETE FROM platform.handles WHERE id=?",id);
        }
        for (Member owner : owners) db.update("DELETE FROM platform.users WHERE id=?",owner.owner());
        store.inventory(150); // Restore the ordinary fixture size.
    }

    DnsService.Receipt submit(Member owner, DnsService.Intent intent) {
        return dns.confirm(owner,intent,new DnsService.Confirmation(intent.preview().previewId(),true));
    }

    @Test
    void previewIsBoundToGrantAndVersion() {
        var owner = member();
        var intent = dns.preview(owner, EXTERNAL);
        var other = member();
        assertThatThrownBy(() -> submit(other,intent)).isInstanceOf(DnsService.Refusal.class);
        assertThatThrownBy(() -> dns.confirm(owner,intent,new DnsService.Confirmation(UUID.randomUUID(),true)))
                .isInstanceOf(DnsService.Refusal.class); // Guessing a confirmation cannot authorize anything.
        assertThat(submit(owner,intent).revision()).isEqualTo(2);
        assertThatThrownBy(() -> submit(owner,intent)).isInstanceOf(DnsService.Refusal.class);
        assertThat(store.owned(owner.owner(),false).appliedMode()).isEqualTo("HOSTED"); // Still awaiting readback.
    }

    @Test
    void securityAndSessionKeepApprovalPrivate() throws Exception {
        var owner = member();
        var auth = UsernamePasswordAuthenticationToken.authenticated(owner,null,List.of());
        var session = new MockHttpSession();
        String choice = json.writeValueAsString(EXTERNAL);
        mvc.perform(post(PATH+"/preview").session(session).with(authentication(auth)).header("Host",HOST)
                .header("Origin","http://"+HOST).contentType("application/json").content(choice))
                .andExpect(status().isForbidden()); // No CSRF proof.
        mvc.perform(post(PATH+"/preview").session(session).with(authentication(auth)).with(csrf().asHeader())
                .header("Host",HOST).header("Origin","http://"+HOST).contentType("application/json")
                .content(choice.replace("cname","owner"))).andExpect(status().isBadRequest());
        var response = mvc.perform(post(PATH+"/preview").session(session).with(authentication(auth))
                .with(csrf().asHeader()).header("Host",HOST).header("Origin","http://"+HOST)
                .contentType("application/json").content(choice)).andExpect(status().isOk())
                .andExpect(jsonPath("$.records[0].type").value("CNAME")).andReturn().getResponse();
        UUID id = UUID.fromString(json.readTree(response.getContentAsString()).path("previewId").asString());
        mvc.perform(put(PATH).session(session).with(authentication(auth)).with(csrf().asHeader())
                .header("Host",HOST).header("Origin","http://"+HOST).contentType("application/json")
                .content(json.writeValueAsString(new DnsService.Confirmation(id,true))))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.state").value("PENDING"));
    }

    @Test
    void oneSlotHasExactlyOneWinner() throws Exception {
        store.inventory(1);
        var intents = List.of(dns.preview(member(),EXTERNAL),dns.preview(member(),EXTERNAL));
        var start = new CyclicBarrier(2); // Both owners have a valid preview before either commits.
        try (var pool = Executors.newFixedThreadPool(2)) {
            var answers = new ArrayList<Future<String>>();
            for (var intent : intents) answers.add(pool.submit(() -> {
                start.await(5,TimeUnit.SECONDS);
                try { return submit(intent.member(),intent).state(); }
                catch (DnsService.Refusal denied) { return denied.code; }
            }));
            assertThat(List.of(answers.getFirst().get(10,TimeUnit.SECONDS),answers.getLast().get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("PENDING","DNS_CAPACITY");
        }
        assertThat(owners.stream().map(m -> store.owned(m.owner(),false).desiredMode()).toList())
                .containsExactlyInAnyOrder("EXTERNAL","HOSTED"); // Losing transaction changed no routing state.
    }

    @Autowired DnsQueue queue; // A second queue instance will use the same durable rows.

    private void due() {
        db.update("UPDATE platform.dns_jobs SET due=now() WHERE handle_id=?",ids.getFirst()); // Skip sleeps in tests.
    }

    @Test
    void onlyOneWorkerWinsAndExpiredWorkRecoversAfterRestart() throws Exception {
        Member owner = member();
        submit(owner,dns.preview(owner,EXTERNAL));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Optional<DnsQueue.Work>> call = () -> { barrier.await(5,TimeUnit.SECONDS); return queue.take(); };
            var first = pool.submit(call); // Separate threads acquire independent PostgreSQL transactions.
            var second = pool.submit(call);
            var results = List.of(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS));
            assertThat(results.stream().filter(Optional::isPresent).count()).isOne();
            var crashed = results.stream().flatMap(Optional::stream).findFirst().orElseThrow();
            db.update("UPDATE platform.dns_jobs SET lease_until=now() WHERE handle_id=?",crashed.handleId());
            var recovered = queue.take().orElseThrow(); // A new lease replaces the interrupted attempt.
            assertThat(recovered.lease()).isNotEqualTo(crashed.lease());
            assertThat(recovered.attempts()).isEqualTo(2);
            queue.verified(crashed,List.of(new DnsQueue.Seen("old","CNAME","pages.github.io")));
            assertThat(store.owned(owner.owner(),false).appliedMode()).isEqualTo("HOSTED");
            assertThat(queue.current(recovered)).isTrue(); // A late result did not unlock its replacement.
        }
    }

    @Test
    void supersededResultCannotOverwriteNewIntent() {
        var owner = member();
        submit(owner,dns.preview(owner,EXTERNAL));
        var old = queue.take().orElseThrow();
        submit(owner,dns.preview(owner,new DnsService.Choice("HOSTED",null)));
        assertThat(queue.take()).isEmpty(); // Wait for the previous request to leave the network.
        queue.verified(old,List.of(new DnsQueue.Seen("stale","CNAME","pages.github.io")));
        assertThat(store.owned(owner.owner(),false).appliedMode()).isEqualTo("HOSTED");
        var replacement = queue.take().orElseThrow();
        assertThat(replacement.revision()).isEqualTo(3);
        assertThat(replacement.action()).isEqualTo("HOSTED");
    }

    @Test
    void honorsRetryAfterAndStopsAtFive() {
        var owner = member();
        submit(owner,dns.preview(owner,EXTERNAL));
        for (int i=1; i<=5; i++) {
            var work = queue.take().orElseThrow();
            assertThat(work.attempts()).isEqualTo(i);
            queue.failed(work,"PROVIDER_BUSY",true,60);
            assertThat(db.queryForObject("SELECT due>now()+interval '55 seconds' FROM platform.dns_jobs WHERE handle_id=?",
                    Boolean.class,work.handleId())).isTrue(); // Respect the provider's longer wait.
            due();
        }
        assertThat(queue.take()).isEmpty();
        assertThat(db.queryForObject("SELECT state FROM platform.dns_jobs WHERE handle_id=?",String.class,ids.getFirst()))
                .isEqualTo("FAILED");
    }

    @Autowired DnsWorker worker;
    @Autowired DnsProvider simulator;
    @Autowired org.madethis.platform.config.PublicIdentity site;
    @Autowired org.springframework.core.env.Environment environment;

    private String state() {
        return db.queryForObject("SELECT state FROM platform.dns_jobs WHERE handle_id=?",String.class,ids.getFirst());
    }

    @Test
    void lostResponseAndPartialChangeRecoverWithOneCreatePerType() {
        var owner = member();
        var dual = new DnsService.Choice("EXTERNAL",new DnsPolicy.Target(null,"8.8.8.8","2606:4700::1111","a".repeat(64)));
        submit(owner,dns.preview(owner,dual));
        // Throw after the provider commits the first change. The queue cannot tell which part succeeded.
        var lost = new DnsProvider() {
            public List<Remote> list() { return simulator.list(); }
            public void create(Remote r) { simulator.create(r); throw new Failure("DNS_UNCERTAIN",true,1); }
            public void update(Remote r) { fail("Unexpected update"); }
            public void delete(Remote r) { fail("Unexpected deletion"); }
        };
        new DnsWorker(store,queue,lost,site,json,environment).runOne();
        assertThat(state()).isEqualTo("PENDING");
        var first = simulator.list().getFirst(); // This ID must survive recovery.
        due();
        worker.runOne(); // A different worker reads the committed remote state before creating anything.
        assertThat(state()).isEqualTo("ACCEPTED");
        assertThat(simulator.list()).hasSize(3).contains(first);
        due();
        worker.runOne();
        assertThat(state()).isEqualTo("ACTIVE");
        assertThat(store.owned(owner.owner(),false).appliedMode()).isEqualTo("EXTERNAL");
        submit(owner,dns.preview(owner,EXTERNAL)); // Replace both addresses and the verification child.
        worker.runOne();
        assertThat(simulator.list()).singleElement().extracting(DnsProvider.Remote::type).isEqualTo("CNAME");
        String id = simulator.list().getFirst().id();
        submit(owner,dns.preview(owner,new DnsService.Choice("EXTERNAL",
                new DnsPolicy.Target("another.github.io",null,null,null))));
        worker.runOne();
        assertThat(simulator.list().getFirst().id()).isEqualTo(id); // One in-place update.
        assertThat(simulator.list().getFirst().value()).isEqualTo("another.github.io");
    }

    @Test
    void collisionsAndDuplicateInventoryNeverCauseDeletion() {
        var owner = member();
        var preview = dns.preview(owner,EXTERNAL);
        submit(owner,preview);
        var foreign = new DnsProvider.Remote(null,preview.preview().name(),"CNAME","outside.github.io","operator",false);
        simulator.create(foreign);
        try {
            worker.runOne();
            assertThat(state()).isEqualTo("FAILED");
            assertThat(simulator.list().getFirst().marker()).isEqualTo("operator");
        } finally {
            db.update("DELETE FROM platform.simulated_dns WHERE marker='operator' AND name=?",foreign.name());
        }
        submit(owner,dns.preview(owner,EXTERNAL));
        worker.runOne();
        var saved = simulator.list().getFirst();
        var duplicate = new DnsProvider() {
            public List<Remote> list() { return List.of(saved,saved); }
            public void create(Remote r) { fail("Duplicate creation"); }
            public void update(Remote r) { fail("Unexpected update"); }
            public void delete(Remote r) { fail("Unexpected deletion"); }
        };
        var restricted = new DnsWorker(store,queue,duplicate,site,json,environment);
        restricted.refresh(); // Inconsistency closes new admissions.
        assertThatThrownBy(() -> submit(owner,dns.preview(owner,EXTERNAL))).isInstanceOf(DnsService.Refusal.class);
        due();
        restricted.runOne();
        assertThat(state()).isEqualTo("FAILED");
        assertThat(simulator.list()).containsExactly(saved);
    }

    @Test
    void ownerSeesSeparateDesiredAndObservedValuesWhileChangingTarget() throws Exception {
        var owner = member();
        var stranger = member();
        submit(owner,dns.preview(owner,EXTERNAL));
        worker.runOne();
        assertThat(dns.status(owner).state()).isEqualTo("ACCEPTED");
        var next = new DnsService.Choice("EXTERNAL",new DnsPolicy.Target("new.github.io",null,null,null));
        submit(owner,dns.preview(owner,next));
        var pending = dns.status(owner);
        assertThat(pending.observed().getFirst().value()).isEqualTo("pages.github.io");
        assertThat(pending.desired().getFirst().value()).isEqualTo("new.github.io");
        var auth = UsernamePasswordAuthenticationToken.authenticated(stranger,null,List.of());
        mvc.perform(get(PATH).header("Host",HOST).with(authentication(auth)).param("owner",owner.owner().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.observed").isEmpty())
                .andExpect(jsonPath("$.state").value("HOSTED"));
        mvc.perform(get(PATH).header("Host",HOST)).andExpect(status().isForbidden());
        store.inventory(0);
        assertThatThrownBy(() -> submit(stranger,dns.preview(stranger,EXTERNAL))).isInstanceOf(DnsService.Refusal.class);
        mvc.perform(get("/").header("Host",store.owned(stranger.owner(),false).handle()+"."+HOST))
                .andExpect(status().isOk()); // A full zone does not prevent normal wildcard hosting.
    }
}
