/*
 * Each example gets a fresh verified owner, session grant and claimed handle.
 * Synthetic fixtures exercise the same transactions as the authenticated API.
 * Another account must never read, alter or reply to the owner's correspondence.
 * Native development and CI use the dedicated test database configured by Spring.
 * Queue workers run under explicit test control so retries need no real waiting.
 * Remove only this test's rows and never send an email to an external provider.
 */
package org.madethis.platform.mail;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*; // Unique claim, session and event identifiers.
import org.junit.jupiter.api.*; // Fixture lifetime and executable examples.
import org.madethis.platform.PostgresIntegrationTest;
import org.madethis.platform.auth.AccountSessions.Member; // The authenticated principal.
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate; // Independent SQL observations.
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

class WebmailTest extends PostgresIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired Mailbox mailbox;
    @Autowired MockMvc mvc;
    private final UUID alias = UUID.randomUUID();
    private final String handle = "mail-"+alias.toString().substring(0,10);
    private final String destination = alias+"@example.org";
    private final String address = handle+"@profiles.test";
    private Member account;
    private final List<UUID> owners = new ArrayList<>();

    @BeforeEach
    void setup() {
        account = member(); // The primary fixture owns exactly one handle.
        db.update("INSERT INTO platform.handles(id,user_id,handle) VALUES (?,?,?)",alias,account.owner(),handle);
    }

    Member member() {
        var id = UUID.randomUUID();
        owners.add(id);
        db.update("INSERT INTO platform.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",id,id+"@example.test");
        var grant = db.queryForObject("""
                INSERT INTO platform.access_grants(user_id,kind,method,reauthenticated_at)
                VALUES (?,'BROWSER','password',now()) RETURNING id
                """,UUID.class,id);
        return new Member(id,grant);
    }

    @AfterEach
    void cleanup() {
        db.update("DELETE FROM platform.mail_suppressions WHERE recipient_hash=?",Outbox.hash(destination));
        db.update("DELETE FROM platform.outbound_mail WHERE alias_id=?",alias);
        db.update("DELETE FROM platform.local_routes WHERE address IN (?,?)",address,destination);
        db.update("DELETE FROM platform.handle_suspensions WHERE handle_id=?",alias);
        db.update("DELETE FROM platform.dns_jobs WHERE handle_id=?",alias);
        db.update("DELETE FROM platform.email_aliases WHERE handle_id=?",alias);
        db.update("DELETE FROM platform.handles WHERE id=?",alias);
        for (var id : owners) db.update("DELETE FROM platform.users WHERE id=?",id);
    }

    void fixture() {
        db.update("INSERT INTO platform.email_aliases(handle_id,owner_id,destination,scope) VALUES (?,?,?,?)",
                alias,account.owner(),destination,UUID.randomUUID());
    }

    UUID copy(String body) {
        var text = new Mailbox.Text("peer@example.org",null,null,"Demo",body,false);
        return tx.execute(t -> mailbox.save(alias,"inbox",text).orElseThrow()); // Commit like a real delivery.
    }

    @Test
    void isolationAndRedaction() {
        fixture();
        var id = copy("private content");
        var value = mailbox.message(account.owner(),id);
        assertThat(value.body()).isEqualTo("private content");
        assertThat(value.toString()).doesNotContain("private content","peer@");
        var other = member();
        assertThatThrownBy(() -> mailbox.message(other.owner(),id)).hasMessage("MAIL_NOT_FOUND");
        db.update("UPDATE platform.handles SET status='SUSPENDED' WHERE id=?",alias);
        assertThatThrownBy(() -> mailbox.message(account.owner(),id)).hasMessage("MAIL_NOT_FOUND");
    }

    @Test
    void quotasCountUtf8AndLeaveAccountMailAlone() {
        fixture();
        int before = db.queryForObject("SELECT count(*) FROM platform.account_mail_attempts",Integer.class);
        assertThatThrownBy(() -> copy("é".repeat(32769))).hasMessage("MAIL_TOO_LARGE");
        var oldest = copy("old");
        db.update("""
                INSERT INTO platform.mail_messages(alias_id,folder,peer,subject,body,delivery,created_at)
                SELECT ?,'inbox','peer@example.org','Demo','new','RECEIVED',now()+interval '1 second'
                FROM generate_series(1,99)
                """,alias);
        copy("newest");
        assertThat(mailbox.usage(alias).messages()).isEqualTo(100);
        assertThat(mailbox.usage(alias).pruned()).isOne();
        assertThatThrownBy(() -> mailbox.message(account.owner(),oldest)).hasMessage("MAIL_NOT_FOUND");
        assertThat(db.queryForObject("SELECT count(*) FROM platform.account_mail_attempts",Integer.class)).isEqualTo(before);
    }

    @Autowired MailRouting routing;
    @Autowired RouteWorker routes;
    @Autowired RoutingProvider provider;

    void activate() {
        routes.refresh(); // Inspect both independent resource counts.
        routing.begin(account,destination);
        routes.runOne();
        assertThat(routing.state(account).state()).isEqualTo("VERIFYING");
        routing.simulate(account); // An explicit external verification event is required.
        routes.runOne();
        var ready=routing.state(account);
        assertThat(ready.state()).isEqualTo("READY");
        routing.decide(account,new MailRouting.Confirmation(ready.revision(),true),true);
        routes.runOne();
        assertThat(routing.state(account).state()).isEqualTo("ACTIVE");
    }

    @Test
    void activationChecksCapacityProofAndExactRule() {
        routes.refresh();
        db.update("UPDATE platform.routing_capacity SET capacity=0");
        assertThatThrownBy(() -> routing.begin(account,destination)).hasMessage("MAIL_CAPACITY");
        routes.refresh();
        assertThatThrownBy(() -> routing.begin(account,address)).hasMessage("INVALID_ADDRESS");
        routing.begin(account,destination);
        routes.runOne();
        var proof=new MailRouting.Confirmation(1,true);
        assertThatThrownBy(() -> routing.decide(account,proof,true)).hasMessage("ROUTE_CONFLICT");
        routing.simulate(account);
        routes.runOne();
        routing.decide(account,proof,true);
        routes.runOne();
        assertThatThrownBy(() -> routing.decide(account,proof,true)).hasMessage("ROUTE_CONFLICT");
        assertThat(provider.list().rules()).singleElement().extracting(RoutingProvider.Entry::address).isEqualTo(address);
        db.update("UPDATE platform.handles SET desired_mode='EXTERNAL',applied_mode='EXTERNAL',revision=revision+1 WHERE id=?",alias);
        assertThat(routing.state(account).state()).isEqualTo("ACTIVE"); // Website revision is independent.
        routing.decide(account,new MailRouting.Confirmation(2,true),false);
        routes.runOne();
        assertThat(provider.list().rules()).isEmpty();
        assertThat(provider.list().destinations()).isEmpty();
        assertThat(routing.state(account).mailUsed()).isTrue();
    }

    @Autowired Inbound inbound;
    private final String secret="synthetic-worker-proof-for-mockmvc-only";

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder worker(String path,UUID id) {
        return post("/internal/mail/"+path).header("Host","profiles.test").header("X-Mail-Key",secret)
                .header("X-Mail-Time",System.currentTimeMillis()).header("X-Event-Id",id).header("X-Envelope-To",address);
    }

    @Test
    void ingressIsRestrictedFreshAndBoundToTheEnvelope() throws Exception {
        activate();
        UUID event=UUID.randomUUID();
        mvc.perform(post("/internal/mail/resolve").header("Host","profiles.test")).andExpect(status().isForbidden());
        mvc.perform(worker("resolve",event).header("Origin","https://profiles.test")).andExpect(status().isForbidden());
        mvc.perform(worker("resolve",event).with(req -> {req.removeHeader("X-Mail-Time");
            req.addHeader("X-Mail-Time","1000000000000");return req;})).andExpect(status().isForbidden());
        mvc.perform(worker("resolve",event)).andExpect(status().isOk()).andExpect(jsonPath("$.destination").value(destination));
        long revision=routing.state(account).revision();
        assertThatThrownBy(() -> inbound.resolve(event,handle+"@other.test")).hasMessage("INACTIVE");
        assertThatThrownBy(() -> inbound.receive(event,address,revision+1,destination,new byte[0],false)).hasMessage("STALE_EVENT");
        for (int i=0;i<2;i++) {
            mvc.perform(worker("inbound",event).header("X-Route-Revision",revision).header("X-Envelope-From",destination)
                    .content("Subject: hello\r\n\r\nexample")).andExpect(status().isOk());
        }
        assertThat(mailbox.usage(alias).messages()).isOne();
        mvc.perform(worker("forward-status",event).header("X-Route-Revision",revision)
                .header("X-Forward-State","FORWARDING")).andExpect(jsonPath("$.permit").value(true));
        db.update("UPDATE platform.mail_events SET resolved_until=now() WHERE id=?",event);
        assertThatThrownBy(() -> inbound.status(event,address,revision,"FORWARDED")).hasMessage("STALE_EVENT");
    }

    private Inbound.Result deliver(UUID event,String raw) {
        var route=inbound.resolve(event,address);
        return inbound.receive(event,address,route.revision(),"sender@example.org",
                raw.getBytes(java.nio.charset.StandardCharsets.UTF_8),false);
    }

    @Test
    void htmlBecomesPlainTextAndAttachmentsNeverReachStorage() {
        var raw="""
                Subject: Project
                Reply-To: Reviewer <reply@example.org>
                Content-Type: multipart/mixed; boundary=parts

                --parts
                Content-Type: text/html; charset=UTF-8

                <b>Hello</b><script>secret()</script><img src="https://invalid.invalid/pixel">
                --parts
                Content-Type: text/plain
                Content-Disposition: attachment; filename="unsafe.txt"

                attachment body
                --parts--
                """;
        var item=MimeText.parse(destination,raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(item.body()).isEqualTo("Hello");
        assertThat(item.replyTo()).isEqualTo("reply@example.org");
        assertThat(item.omitted()).isTrue();
        var longText=MimeText.parse(destination,("Content-Type: text/plain; charset=UTF-8\r\n\r\n"+"€".repeat(25000))
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(longText.body().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(65536);
        assertThat(longText.body()).doesNotContain("�");
        assertThatThrownBy(() -> MimeText.parse(destination,new byte[2097153])).hasMessage("MAIL_TOO_LARGE");
    }

    @Test
    void redeliveryMatchesStableContentWhileMissingAndReusedIdsPreserveDistinctMail() {
        activate();
        String raw="Subject: demo\r\n\r\nhello";
        deliver(UUID.randomUUID(),raw);
        deliver(UUID.randomUUID(),raw);
        String identified="Message-ID: <id@example.org>\r\n"+raw;
        deliver(UUID.randomUUID(),identified);
        assertThat(deliver(UUID.randomUUID(),"Received: changed\r\n"+identified).storage()).isEqualTo("DUPLICATE");
        deliver(UUID.randomUUID(),identified+" again");
        assertThat(mailbox.usage(alias).messages()).isEqualTo(4);
    }

    @Test
    void confirmedAndAmbiguousForwardsAreNeverRepeated() {
        activate(); // Arrange a verified inbox. Two event IDs may carry the same original.
        long revision=routing.state(account).revision();
        for (var result:List.of("FORWARDED","UNCERTAIN")) {
            var raw="Message-ID: <demo@example.org>\r\n\r\n"+result;
            UUID first=UUID.randomUUID(), second=UUID.randomUUID();
            deliver(first,raw);
            assertThat(inbound.status(first,address,revision,"FORWARDING").permit()).isTrue();
            if (result.equals("FORWARDED")) inbound.status(first,address,revision,result);
            else {
                // Simulate a worker disappearing just after forwarding the original.
                db.update("UPDATE platform.mail_events SET resolved_until=now()-interval '3 minutes' WHERE id=?",first);
                inbound.expire();
            }
            deliver(second,raw);
            assertThat(inbound.status(second,address,revision,"FORWARDING"))
                    .isEqualTo(new Inbound.Result("DUPLICATE",result,false));
        }
    }

    @Test
    void storageFailureAllowsForwardingButDisableRevokesPermission() {
        activate();
        db.update("""
                INSERT INTO platform.mail_messages(alias_id,folder,peer,subject,body,delivery)
                SELECT ?,'sent','peer@example.org','Demo','queued','QUEUED' FROM generate_series(1,100)
                """,alias);
        long revision=routing.state(account).revision();
        UUID full=UUID.randomUUID(), large=UUID.randomUUID();
        assertThat(deliver(full,"Subject: hi\r\n\r\ntext").storage()).isEqualTo("FULL");
        assertThat(inbound.status(full,address,revision,"FORWARDING").permit()).isTrue();
        inbound.resolve(large,address);
        assertThat(inbound.receive(large,address,revision,destination,new byte[0],true).storage()).isEqualTo("OVERSIZE");
        routing.decide(account,new MailRouting.Confirmation(revision,true),false);
        assertThatThrownBy(() -> inbound.status(large,address,revision,"FORWARDING")).hasMessage("INACTIVE");
        routes.runOne();
    }

    @Autowired MailReader reader;

    @Test
    void pagesReadStateAndExpiryBelongToOneClaim() {
        activate();
        reader.sample(account); // Arrange a privately forwarded message.
        UUID id=reader.list(account,"inbox",0,20).items().getFirst().id();
        copy("another");
        assertThat(reader.list(account,"inbox",0,1).more()).isTrue();
        assertThat(reader.list(account,"inbox",1,1).more()).isFalse();
        assertThatThrownBy(() -> reader.list(account,"inbox",0,101)).hasMessage("INVALID_PAGE");
        reader.change(account,id,true,false);
        assertThat(reader.open(account,id).readAt()).isNotNull();
        var stranger=member();
        assertThatThrownBy(() -> reader.change(stranger,id,null,true)).hasMessage("NO_HANDLE");
        reader.change(account,id,null,true);
        assertThatThrownBy(() -> reader.open(account,id)).hasMessage("MAIL_NOT_FOUND");
        db.update("UPDATE platform.mail_messages SET created_at=now()-interval '91 days' WHERE alias_id=?",alias);
        assertThat(reader.list(account,"inbox",0,20).items()).isEmpty();
        reader.prune();
        assertThat(mailbox.usage(alias).pruned()).isOne();
    }

    @Autowired Compose compose;
    @Autowired tools.jackson.databind.ObjectMapper json;

    @Test
    void onlyAnOwnedSenderAndOneExplicitRecipientReachReview() {
        activate();
        reader.sample(account);
        UUID source=reader.list(account,"inbox",0,20).items().getFirst().id();
        var draft=new Compose.Draft("team@example.org","Re: Portfolio","Thanks",source);
        assertThat(compose.review(account,draft).from()).isEqualTo(address);
        assertThat(compose.validate(account,draft).referenceId()).contains("@example.org>");
        var other=member();
        assertThatThrownBy(() -> compose.validate(other,draft)).hasMessage("MAIL_NOT_FOUND");
        assertThatThrownBy(() -> compose.validate(account,new Compose.Draft(destination,"Hi","Body",source))).hasMessage("INVALID_REPLY");
        for (var invalid:List.of("x@example.org,y@example.org",address,"x@example.org\r\nCc: more@example.org")) {
            assertThatThrownBy(() -> compose.review(account,new Compose.Draft(invalid,"Hi","Body",null))).hasMessage("INVALID_ADDRESS");
        }
        assertThatThrownBy(() -> compose.review(account,new Compose.Draft(destination,"a\nb","body",null))).hasMessage("INVALID_SUBJECT");
        assertThatThrownBy(() -> compose.review(account,new Compose.Draft(destination,"Hi","€".repeat(22000),null))).hasMessage("INVALID_BODY");
        // Verify the real JSON boundary rejects extra fields, including a spoofed From address.
        for (var key:List.of("from","replyTo","cc","bcc","attachments","headers")) {
            String extra="{\"to\":\"one@example.org\",\"subject\":\"Hi\",\"body\":\"hello\",\""+key+"\":\"x\"}";
            assertThatThrownBy(() -> json.readValue(extra,Compose.Draft.class)).isInstanceOf(RuntimeException.class);
        }
        assertThat(reader.list(account,"sent",0,20).items()).isEmpty(); // A review never sends.
    }

    @Autowired Outbox outbox;
    private Outbox.Request request(String text) {
        return new Outbox.Request(new Compose.Draft(destination,"Review",text,null),routing.state(account).revision(),true,true);
    }

    @Test
    void concurrentReplayCostsOneReservationEvenAfterDeletion() throws Exception {
        activate();
        var key=UUID.randomUUID();
        var request=request("One click");
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first=pool.submit(()->outbox.queue(account,key,request));
            var second=pool.submit(()->outbox.queue(account,key,request));
            var receipt=first.get();
            assertThat(second.get()).isEqualTo(receipt);
            reader.change(account,receipt.id(),null,true);
            assertThat(outbox.queue(account,key,request).status()).isEqualTo("CANCELLED");
        }
        assertThatThrownBy(()->outbox.queue(account,key,request("Different"))).hasMessage("KEY_CONFLICT");
        for (int i=1;i<5;i++) outbox.queue(account,UUID.randomUUID(),request("Note "+i));
        assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),request)).hasMessage("SEND_LIMIT");
        assertThat(reader.list(account,"sent",0,20).items()).hasSize(4);
    }

    @Test
    void consentSuppressionAndRollingMonthAreIndependent() {
        activate();
        var value=request("Example");
        var missing=new Outbox.Request(value.draft(),value.revision(),true,false);
        assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),missing)).hasMessage("CONFIRMATION_REQUIRED");
        db.update("INSERT INTO platform.mail_suppressions VALUES (?,'BOUNCED',now()+interval '1 day')",Outbox.hash(destination));
        assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),value)).hasMessage("SEND_BLOCKED");
        db.update("DELETE FROM platform.mail_suppressions WHERE recipient_hash=?",Outbox.hash(destination));
        // Put the previous 30 reservations outside today's window and inside this month's.
        db.update("""
                INSERT INTO platform.outbound_mail(id,owner_id,alias_id,revision,request_key,payload_hash,recipient_hash,created_at)
                SELECT gen_random_uuid(),?,?,2,gen_random_uuid(),'test','test',now()-interval '7 days'
                FROM generate_series(1,30)
                """,account.owner(),alias);
        assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),value)).hasMessage("SEND_LIMIT");
        assertThat(mailbox.usage(alias).messages()).isZero();
    }

    @Autowired Delivery delivery;
    @Autowired UserMailSender sender;

    @Test
    void transientRetryKeepsIdentityAndLostAcceptanceStopsRetries() throws Exception {
        activate();
        var id=outbox.queue(account,UUID.randomUUID(),request("Thank you")).id();
        delivery.process(letter->{
            assertThat(letter.from()).isEqualTo(address); // The relay sees the owned alias.
            assertThat(letter.id()).isEqualTo(id);
            return UserMailSender.Outcome.TEMPORARY;
        });
        assertThat(reader.open(account,id).delivery()).isEqualTo("QUEUED");
        db.update("UPDATE platform.outbound_mail SET due=now() WHERE id=?",id); // Advance the retry deadline.
        delivery.process(letter->{
            assertThat(letter.id()).isEqualTo(id);
            throw new IllegalStateException("Simulated connection loss");
        });
        delivery.process(letter->{throw new AssertionError("Must not retry ambiguous submission");});
        assertThat(reader.open(account,id).delivery()).isEqualTo("UNCERTAIN");
        var mail=sender.render(new UserMailSender.Letter(id,address,destination,"Hi","Text","<source@example.org>"));
        assertThat(mail.getMessageID()).isEqualTo("<"+id+"@profiles.test>");
        assertThat(mail.getHeader("In-Reply-To",null)).isEqualTo("<source@example.org>");
        assertThat(mail.getAllRecipients()).hasSize(1);
        assertThat(mail.getSession().getProperty("mail.smtp.starttls.required")).isEqualTo("true");
        assertThat(mail.getSession().getProperty("mail.smtp.ssl.checkserveridentity")).isEqualTo("true");
        var settings=new org.springframework.mock.env.MockEnvironment().withProperty("APP_ENV","production")
                .withProperty("WEBMAIL_SEND_ENABLED","true");
        assertThat(new UserMailSender(settings).ready()).isFalse();
    }

    @Test
    void providerFeedbackSuppressesPendingAndFutureDelivery() {
        activate();
        var first=outbox.queue(account,UUID.randomUUID(),request("First")).id();
        delivery.runOne(); // Local transport builds the MIME message, then simulates acceptance.
        assertThat(reader.open(account,first).delivery()).isEqualTo("ACCEPTED");
        var second=outbox.queue(account,UUID.randomUUID(),request("Second")).id();
        db.update("INSERT INTO platform.mail_feedback VALUES (?,'BOUNCED')",first);
        delivery.runOne();
        assertThat(reader.open(account,first).delivery()).isEqualTo("BOUNCED");
        assertThat(reader.open(account,second).delivery()).isEqualTo("CANCELLED");
        db.update("INSERT INTO platform.mail_feedback VALUES (?,'COMPLAINT')",first);
        delivery.runOne();
        assertThat(reader.open(account,first).delivery()).isEqualTo("COMPLAINT");
        assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),request("Third"))).hasMessage("SEND_BLOCKED");
    }

    @Test
    void rejectionAndProcessLossGiveDifferentResults() {
        activate();
        var lost=outbox.queue(account,UUID.randomUUID(),request("Uncertain")).id();
        db.update("UPDATE platform.outbound_mail SET state='SUBMITTING',due=now()-interval '1 minute' WHERE id=?",lost);
        delivery.runOne();
        assertThat(reader.open(account,lost).delivery()).isEqualTo("UNCERTAIN");
        var refused=outbox.queue(account,UUID.randomUUID(),request("Refused")).id();
        delivery.process(letter->UserMailSender.Outcome.REJECTED);
        assertThat(reader.open(account,refused).delivery()).isEqualTo("REJECTED");
        assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),request("Again"))).hasMessage("SEND_BLOCKED");
    }

    @Autowired MailLifecycle lifecycle;
    @Autowired org.madethis.platform.claim.ClaimService claims;

    private void withdraw(Member actor,boolean suspend) throws Exception {
        String host="profiles.test:8080";
        String endpoint=suspend ? "/api/v1/admin/handles/"+alias+"/suspend" : "/api/v1/me/handle/release";
        var auth=org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(actor,null,List.of());
        mvc.perform(post(endpoint).with(authentication(auth)).with(csrf().asHeader()).header("Host",host)
                .header("Origin","http://"+host).contentType("application/json")
                .content(suspend ? "{\"confirmed\":true,\"reason\":\"SPAM\"}" :
                        "{\"confirmed\":true,\"handle\":\""+handle+"\"}")).andExpect(status().isAccepted());
    }

    @Test
    void releaseWaitsForVerifiedCleanupAndRetiresMailEvenBeyondTheHold() throws Exception {
        activate();
        var id=outbox.queue(account,UUID.randomUUID(),request("Must stop")).id();
        withdraw(account,false);
        assertThat(db.queryForObject("SELECT state FROM platform.outbound_mail WHERE id=?",String.class,id)).isEqualTo("CANCELLED");
        assertThatThrownBy(()->inbound.resolve(UUID.randomUUID(),address)).hasMessage("INACTIVE");
        assertThatThrownBy(()->reader.open(account,id)).hasMessage("MAIL_NOT_FOUND");
        lifecycle.finishOne();
        assertThat(claims.dashboard(account.owner()).status()).isEqualTo("CLEANUP");
        db.update("UPDATE platform.email_aliases SET operation=NULL,state='FAILED' WHERE handle_id=?",alias);
        withdraw(account,false); // A retry still needs the exact handle and fresh owner proof.
        routes.runOne();
        lifecycle.finishOne();
        assertThat(provider.list().rules()).isEmpty();
        assertThat(claims.dashboard(account.owner()).claimAfter()).isNotNull();
        assertThat(db.queryForObject("SELECT status FROM platform.handles WHERE id=?",String.class,alias)).isEqualTo("RETIRED");
        assertThat(db.queryForObject("SELECT count(*) FROM platform.mail_messages WHERE alias_id=?",Integer.class,alias)).isZero();
        // Advance both possible clocks. Only temporary holds have a deadline.
        db.update("UPDATE platform.users SET claim_after=now()-interval '1 day' WHERE id=?",account.owner());
        db.update("UPDATE platform.handles SET hold_until=now()-interval '1 day' WHERE id=? AND status='HELD'",alias);
        var next=member();
        assertThat(claims.search(handle).available()).isFalse();
        // fix: ClaimService keeps its error code in a field. Assert the public HTTP contract.
        var auth=org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(next,null,List.of());
        mvc.perform(post("/api/v1/handles").with(authentication(auth)).with(csrf().asHeader())
                .header("Host","profiles.test:8080").header("Origin","http://profiles.test:8080")
                .contentType("application/json").content("{\"handle\":\""+handle+"\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HANDLE_TAKEN"));
    }

    @Test
    void suspensionRetainsOwnershipButRevokesRouteAndQueue() throws Exception {
        activate();
        var id=outbox.queue(account,UUID.randomUUID(),request("Stop")).id();
        var admin=member();
        db.update("INSERT INTO platform.user_roles(user_id,role) VALUES (?,'ADMIN')",admin.owner());
        withdraw(admin,true);
        assertThatThrownBy(()->inbound.resolve(UUID.randomUUID(),address)).hasMessage("INACTIVE");
        assertThat(db.queryForObject("SELECT state FROM platform.outbound_mail WHERE id=?",String.class,id)).isEqualTo("CANCELLED");
        routes.runOne();
        lifecycle.finishOne();
        assertThat(claims.dashboard(account.owner()).status()).isEqualTo("SUSPENDED");
        assertThat(provider.list().rules()).isEmpty();
    }

    @Test
    void abandonedVerificationExpiresWithoutRetiringAnUnusedName() throws Exception {
        routes.refresh();
        routing.begin(account,destination);
        routes.runOne();
        db.update("UPDATE platform.email_aliases SET started_at=now()-interval '25 hours' WHERE handle_id=?",alias);
        routes.refresh();
        routes.runOne();
        assertThat(routing.state(account).state()).isEqualTo("DISABLED");
        withdraw(account,false);
        lifecycle.finishOne();
        assertThat(db.queryForObject("SELECT status FROM platform.handles WHERE id=?",String.class,alias)).isEqualTo("HELD");
    }

    @Test
    void globalLimitsCountOtherSendersAndRetryAttemptsSeparately() {
        activate();
        // Arrange unrelated senders without filling this user's mailbox.
        db.update("""
                INSERT INTO platform.outbound_mail(id,owner_id,alias_id,revision,request_key,payload_hash,recipient_hash,created_at,state)
                SELECT gen_random_uuid(),gen_random_uuid(),?,2,gen_random_uuid(),'test','test',now(),'CANCELLED'
                FROM generate_series(1,80)
                """,alias);
        assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),request("Global day"))).hasMessage("SEND_LIMIT");
        db.update("UPDATE platform.outbound_mail SET created_at=now()-interval '2 days' WHERE alias_id=?",alias);
        db.update("""
                INSERT INTO platform.outbound_mail(id,owner_id,alias_id,revision,request_key,payload_hash,recipient_hash,created_at,state)
                SELECT gen_random_uuid(),gen_random_uuid(),?,2,gen_random_uuid(),'test','test',now()-interval '3 days','CANCELLED'
                FROM generate_series(1,2320)
                """,alias);
        assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),request("Global month"))).hasMessage("SEND_LIMIT");
        db.update("DELETE FROM platform.outbound_mail WHERE alias_id=?",alias);
        var id=outbox.queue(account,UUID.randomUUID(),request("Wait for quota")).id();
        db.update("INSERT INTO platform.mail_attempts SELECT ?,now() FROM generate_series(1,80)",id);
        delivery.process(letter->{throw new AssertionError("No provider allowance");});
        assertThat(reader.open(account,id).delivery()).isEqualTo("QUEUED");
    }

    @Test
    void uncertainSenderAndLongUnicodeSubjectPreserveDistinctDeliveries() {
        String raw="Message-ID: <a@example.org>\r\nSubject: short\r\n\r\nHi";
        var missing=MimeText.parse("unknown",raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(MimeText.fingerprint(missing)).isNull();
        var subject="a".repeat(198)+"😀"+"tail";
        var mime=raw.replace("short",subject);
        var message=MimeText.parse(destination,mime.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(message.subject()).endsWith("😀…");
        assertThat(message.omitted()).isTrue();
    }

    @Test
    void operatorHoldsBlockNewSendsAndDeliveryAndPreserveWithdrawal() {
        try {
            db.update("UPDATE platform.controls SET hold_alias=true,max_queue=1");
            assertThatThrownBy(()->routing.begin(account,destination)).hasMessage("ROUTING_UNAVAILABLE");
            db.update("UPDATE platform.controls SET hold_alias=false");
            activate();
            var first=outbox.queue(account,UUID.randomUUID(),request("First"));
            assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),request("Full"))).hasMessage("SEND_LIMIT");
            db.update("UPDATE platform.controls SET hold_send=true,hold_alias=true");
            delivery.runOne(); // A hold must also stop the already queued item.
            assertThat(db.queryForObject("SELECT state FROM platform.outbound_mail WHERE id=?",String.class,first.id())).isEqualTo("QUEUED");
            assertThatThrownBy(()->outbox.queue(account,UUID.randomUUID(),request("Paused"))).hasMessage("SENDING_DISABLED");
            routing.decide(account,new MailRouting.Confirmation(routing.state(account).revision(),true),false);
            routes.runOne();
            assertThat(routing.state(account).state()).isEqualTo("DISABLED");
        } finally {
            db.update("UPDATE platform.controls SET hold_alias=false,hold_send=false,max_queue=80");
        }
    }
}
