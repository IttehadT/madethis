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
        db.update("UPDATE platform.access_grants SET reauthenticated_at=NULL WHERE id=?",admin.grant());
        mvc.perform(browser(get(queue),admin)).andExpect(status().isPreconditionRequired());
    }
}
