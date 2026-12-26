/*
 * Send complete browser requests through Spring Security and real PostgreSQL.
 * Every test owns synthetic rows inside a transaction rolled back by Spring.
 * The private setup command runs against one exact account and expires old sessions.
 * Assert that the queue never contains an email address or account identifier.
 * A leased mailbox prevents restoration until cleanup is confirmed.
 * Ordinary accounts cannot decide, even after a recent password check.
 * A separate peer exercises the report budget without weakening application limits.
 */
package org.madethis.platform.operations;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.madethis.platform.PostgresIntegrationTest;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
class SafetyTest extends PostgresIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    private final UUID claim = UUID.randomUUID();
    private final String host = "127.0.0.1:4200";

    Member account() {
        var id = UUID.randomUUID();
        db.update("INSERT INTO platform.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",id,id+"@example.test");
        return session(id);
    }

    Member session(UUID owner) {
        var grant = UUID.randomUUID();
        db.update("INSERT INTO platform.access_grants(id,user_id,kind,method,reauthenticated_at) VALUES (?,?,'BROWSER','password',now())",grant,owner);
        return new Member(owner,grant);
    }

    MockHttpServletRequestBuilder browser(MockHttpServletRequestBuilder req, Member user) {
        return req.header("Host",host).with(authentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of())))
                .with(r->{r.setRemoteAddr("192.0.2.83");return r;});
    }

    MockHttpServletRequestBuilder submit(String path, String body) {
        return post("/api/v1/"+path).header("Origin","http://"+host).with(csrf().asHeader())
                .session(new org.springframework.mock.web.MockHttpSession()).contentType("application/json").content(body);
    }

    MockHttpServletRequestBuilder report(String peer) {
        return submit("public/reports","{\"handle\":\"Review-Me\",\"reason\":\"SPAM\"}").header("Host",host)
                .with(r->{r.setRemoteAddr(peer);return r;});
    }

    @Test
    void guestsHaveASeparateBudgetEvenWhenThereIsNoClaim() throws Exception {
        // The counter charges failed submissions too, with no database writes to an unknown name.
        for (int i=0;i<5;i++) mvc.perform(report("192.0.2.81")).andExpect(status().isAccepted());
        mvc.perform(report("192.0.2.81")).andExpect(status().isTooManyRequests());
        mvc.perform(report("192.0.2.82").with(csrf().asHeader().useInvalidToken())).andExpect(status().isForbidden());
    }

    @Test
    void reviewNeedsRecentAdminAndConfirmedWithdrawal() throws Exception {
        var owner=account();
        var operator=account();
        db.update("INSERT INTO platform.handles(id,user_id,handle) VALUES (?,?,'review-me')",claim,owner.owner());
        db.update("INSERT INTO platform.email_aliases(handle_id,owner_id,scope,state,destination) VALUES (?,?,gen_random_uuid(),'READY','private@example.test')",
                claim,owner.owner());
        // Suspension must withdraw the public copy permanently, even if moderation later restores the name.
        db.update("INSERT INTO platform.publications(handle_id,user_id,revision,snapshot) VALUES (?,?,1,'{}')",claim,owner.owner());
        mvc.perform(report("192.0.2.84")).andExpect(status().isAccepted());
        mvc.perform(report("192.0.2.84")).andExpect(status().isAccepted()); // Coalesced.
        String queue="/api/v1/admin/reports";
        mvc.perform(browser(get(queue),owner)).andExpect(status().isForbidden());
        db.queryForObject("SELECT set_config('madethis.admin_id',?,true)",String.class,operator.owner().toString());
        db.queryForObject("SELECT set_config('madethis.admin_action','GRANT ADMIN',true)",String.class);
        db.execute(Files.readString(Path.of("../infra/scripts/admin.sql"))); // Same setup as the operator.
        mvc.perform(browser(get(queue),operator)).andExpect(status().isForbidden()); // Previous session ended.
        var admin=session(operator.owner());
        String result=mvc.perform(browser(get(queue),admin)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(result).contains("review-me","SPAM").doesNotContain("@",owner.owner().toString());
        String path="admin/handles/"+claim+"/";
        mvc.perform(browser(submit(path+"suspend","{\"confirmed\":true,\"reason\":\"SPAM\"}"),admin))
                .andExpect(status().isAccepted());
        String body="{\"confirmed\":true,\"revision\":2}";
        mvc.perform(browser(submit(path+"restore",body),owner)).andExpect(status().isForbidden());
        mvc.perform(browser(submit(path+"restore",body),admin)).andExpect(status().isConflict());
        db.update("UPDATE platform.email_aliases SET state='DISABLED',operation=NULL,destination=NULL WHERE handle_id=?",claim);
        mvc.perform(browser(submit(path+"restore",body),admin)).andExpect(status().isNoContent());
        mvc.perform(browser(submit(path+"restore",body),admin)).andExpect(status().isConflict()); // Cannot replay.
        assertThat(db.queryForObject("SELECT status FROM platform.handles WHERE id=?",String.class,claim)).isEqualTo("ACTIVE");
        assertThat(db.queryForObject("SELECT count(*) FROM platform.publications WHERE handle_id=?",Integer.class,claim)).isZero();
        db.update("UPDATE platform.access_grants SET reauthenticated_at=NULL WHERE id=?",admin.grant());
        mvc.perform(browser(get(queue),admin)).andExpect(status().isPreconditionRequired());
    }

    private MockHttpServletRequestBuilder erase(Member member, String body) {
        return browser(delete("/api/v1/me"),member).header("Origin","http://"+host)
                .session(new org.springframework.mock.web.MockHttpSession()).with(csrf().asHeader())
                .contentType("application/json").content(body);
    }

    @Test
    void exportAndDeletionArePrivateAndDoNotWaitForProviderRecovery() throws Exception {
        var owner=account();
        var other=account();
        var old=session(owner.owner()); // Another device must lose access on the same commit.
        db.update("INSERT INTO platform.handles(id,user_id,handle,mail_used) VALUES (?,?,'erase-me',true)",claim,owner.owner());
        db.update("""
                INSERT INTO platform.email_aliases(handle_id,owner_id,scope,state,destination)
                VALUES (?,?,gen_random_uuid(),'READY','private@example.test')
                """,claim,owner.owner());
        db.update("""
                INSERT INTO platform.mail_messages(alias_id,folder,peer,subject,body,delivery)
                VALUES (?,'inbox','peer@example.test','Test','Retained text','RECEIVED')
                """,claim);
        db.update("""
                INSERT INTO platform.publications(handle_id,user_id,revision,snapshot)
                VALUES (?,?,1,'{"personal":{"fullName":"Public example"}}')
                """,claim,owner.owner());
        String path="/api/v1/me/export";
        String yes="{\"confirmed\":true}";
        db.update("UPDATE platform.access_grants SET reauthenticated_at=NULL WHERE id=?",old.grant());
        mvc.perform(browser(get(path),old)).andExpect(status().isPreconditionRequired());
        mvc.perform(erase(old,yes)).andExpect(status().isPreconditionRequired());
        var otherData=mvc.perform(browser(get(path),other)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(otherData).doesNotContain("Retained text","private@example.test","Public example");
        var own=mvc.perform(browser(get(path),owner)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store")).andReturn().getResponse().getContentAsString();
        assertThat(own).contains("Retained text","private@example.test","erase-me","Public example").doesNotContain(
                "password_hash","secret","token",owner.grant().toString(),other.owner().toString());
        mvc.perform(erase(owner,"{\"confirmed\":false}")).andExpect(status().isBadRequest());
        mvc.perform(erase(owner,yes).with(csrf().asHeader().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(erase(owner,yes)).andExpect(status().isAccepted());
        mvc.perform(browser(get(path),old)).andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT count(*) FROM platform.publications WHERE handle_id=?",Integer.class,claim)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM platform.mail_messages WHERE alias_id=?",Integer.class,claim)).isZero();
        assertThat(db.queryForObject("SELECT status FROM platform.handles WHERE id=?",String.class,claim)).isEqualTo("CLEANUP");
        assertThat(db.queryForObject("SELECT operation FROM platform.email_aliases WHERE handle_id=?",String.class,claim)).isEqualTo("REMOVE");
    }

    @Test
    void staleRecoveryCannotResurrectAccountsClaimsOrMailNames() throws Exception {
        var deleted=account();
        var suspended=account();
        db.update("INSERT INTO platform.handles(id,user_id,handle) VALUES (?,?,'disabled')",claim,suspended.owner());
        db.execute("CREATE TEMP TABLE recovery(kind text,identity uuid,label text) ON COMMIT DROP");
        db.update("INSERT INTO recovery VALUES ('DELETE',?,NULL),('SUSPENDED',?,'disabled'),('RETIRED',gen_random_uuid(),'past-mail')",
                deleted.owner(),claim);
        var replay=Files.readString(Path.of("../infra/scripts/replay.sql"));
        db.execute(replay); // Simulate the restore after a crash, without touching the development database.
        db.execute(replay); // An interrupted rehearsal can be repeated safely.
        assertThat(db.queryForObject("SELECT count(*) FROM platform.users WHERE id=?",Integer.class,deleted.owner())).isZero();
        assertThat(db.queryForObject("SELECT status FROM platform.handles WHERE id=?",String.class,claim)).isEqualTo("SUSPENDED");
        assertThat(db.queryForObject("SELECT status FROM platform.handles WHERE handle='past-mail'",String.class)).isEqualTo("RETIRED");
        assertThat(db.queryForObject("SELECT count(*) FROM platform.access_grants",Integer.class)).isZero();
    }

    @Test
    void deleteDetachesHostedNameAndExpiresOnlyOldCompletedMarkers() throws Exception {
        var user=account();
        db.update("INSERT INTO platform.handles(id,user_id,handle,mail_used) VALUES (?,?,'gone-mail',true)",claim,user.owner());
        mvc.perform(erase(user,"{\"confirmed\":true}")).andExpect(status().isAccepted());
        assertThat(db.queryForObject("SELECT status FROM platform.handles WHERE id=?",String.class,claim)).isEqualTo("RETIRED");
        assertThat(db.queryForObject("SELECT count(*) FROM platform.users WHERE id=?",Integer.class,user.owner())).isZero();
        assertThat(db.update("UPDATE platform.deletions SET requested_at=now()-interval '91 days' WHERE owner_id=?",user.owner())).isOne();
        privacy.finish();
        assertThat(db.queryForObject("SELECT count(*) FROM platform.deletions WHERE owner_id=?",Integer.class,user.owner())).isZero();
    }

    @Autowired Privacy privacy; // Drive the scheduled sweep on demand.

    @Test
    void privateMetricsAlertOnStorageAndProviderFailureWithoutLeakingOwners() throws Exception {
        var actor=account();
        String path="/api/v1/admin/operations";
        mvc.perform(browser(get(path),actor)).andExpect(status().isForbidden());
        db.update("INSERT INTO platform.user_roles(user_id,role) VALUES (?,'ADMIN')",actor.owner());
        db.update("UPDATE platform.controls SET max_bytes=1,hold_signup=true");
        db.update("INSERT INTO platform.handles(id,user_id,handle) VALUES (?,?,'private-case')",claim,actor.owner());
        db.update("""
                INSERT INTO platform.email_aliases(handle_id,owner_id,scope,state,destination)
                VALUES (?,?,gen_random_uuid(),'FAILED','private@example.test')
                """,claim,actor.owner());
        var response=mvc.perform(browser(get(path),actor).header("X-Request-ID","untrusted"))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getHeader("X-Request-ID")).matches("[a-f0-9-]{36}");
        assertThat(response.getContentAsString()).contains("STORAGE_PRESSURE","OPERATOR_HOLD","PROVIDER_FAILURE")
                .doesNotContain("private-case","@",actor.owner().toString());
        mvc.perform(submit("auth/register","{\"email\":\"paused@example.test\"}").header("Host",host))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(browser(get("/api/v1/me/export"),actor)).andExpect(status().isOk()); // Still accessible.
    }
}
