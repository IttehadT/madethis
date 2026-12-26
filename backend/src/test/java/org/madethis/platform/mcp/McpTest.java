/*
 * Exercise real Spring authorization filters and the MCP HTTP router.
 * Synthetic principals own disposable rows in the PostgreSQL test database.
 * Nimbus signs local examples using the ephemeral test key.
 * Each negative test changes just one trust decision.
 * A forbidden wildcard, missing proof and expired token fail separately.
 * Never print bearer tokens or put them into tracked test configuration.
 * Later tests walk the full authorization flow using the same HTTP client.
 */
package org.madethis.platform.mcp;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*;
import java.time.Instant;
import org.junit.jupiter.api.*;
import org.madethis.platform.PostgresIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.oauth2.jwt.*;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.JWKSet;

class McpTest extends PostgresIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired McpSite site;
    @Autowired JwtDecoder decoder;
    private final UUID owner=UUID.randomUUID(), grant=UUID.randomUUID();

    @BeforeEach
    void setup() {
        db.update("INSERT INTO platform.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",owner,owner+"@example.test");
        db.update("INSERT INTO platform.access_grants(id,user_id,kind,method) VALUES (?,?,'MCP','fixture')",grant,owner);
        // Only direct JWT tests need a synthetic read grant. Flow tests obtain separate real consent.
        db.update("""
                INSERT INTO oauth2_authorization(id,registered_client_id,principal_name,authorization_grant_type,
                    connection,authorized_scopes) VALUES (?,'local-lab',?,'authorization_code',?,'profile:read')
                """,grant.toString(),owner.toString(),grant);
    }

    private final UUID other=UUID.randomUUID(); // A second account for ownership and contention tests.

    @AfterEach
    void cleanup() {
        db.update("DELETE FROM platform.dns_jobs WHERE handle_id IN (SELECT id FROM platform.handles WHERE user_id=?)",owner);
        db.update("DELETE FROM platform.handles WHERE user_id IN (?,?)",owner,other); // Remove only our names.
        db.update("DELETE FROM platform.users WHERE id IN (?,?)",owner,other); // Grant deletion cascades.
    }

    String token(String issuer,String resource,int lifetime) {
        var encoder=new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(site.key)));
        var jwt=JwtClaimsSet.builder().subject(owner.toString()).issuer(issuer).audience(List.of(resource))
                .issuedAt(Instant.now().minusSeconds(5)).expiresAt(Instant.now().plusSeconds(lifetime))
                .claim("scope",List.of("profile:read")).claim("grant",grant.toString()).build();
        return encoder.encode(JwtEncoderParameters.from(jwt)).getTokenValue();
    }

    @Test
    void onlyTheMainHostCanDiscoverAndReachTheRouter() throws Exception {
        mvc.perform(get("/.well-known/oauth-protected-resource/mcp").header("Host",site.host))
                .andExpect(status().isOk()).andExpect(jsonPath("$.resource").value(site.resource))
                .andExpect(jsonPath("$.authorization_servers[0]").value(site.issuer));
        mvc.perform(post("/mcp").header("Host","other.profiles.test:8080")).andExpect(status().isForbidden());
        mvc.perform(post("/mcp").header("Host",site.host).header("Origin","https://other.test"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/mcp").header("Host",site.host)).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate","Bearer resource_metadata=\""+site.issuer+"/.well-known/oauth-protected-resource/mcp\""));
    }

    @Test
    void wrongAudienceIssuerExpiryAndRevokedGrantFail() {
        var valid=token(site.issuer,site.resource,300);
        assertThat(decoder.decode(valid).getSubject()).isEqualTo(owner.toString());
        for (var invalid:List.of(token(site.issuer,"https://other.test/mcp",300),
                token("https://other.test",site.resource,300),token(site.issuer,site.resource,-1))) {
            assertThatThrownBy(()->decoder.decode(invalid)).isInstanceOf(JwtException.class);
        }
        db.update("DELETE FROM platform.access_grants WHERE id=?",grant);
        assertThatThrownBy(()->decoder.decode(valid)).isInstanceOf(JwtException.class);
    }

    @Test
    void validGrantCanInitializeTheActualSpringAiTransport() throws Exception {
        String bearer=token(site.issuer,site.resource,300);
        mvc.perform(post("/mcp").header("Host",site.host).header("Authorization","Bearer "+bearer)
                .accept("application/json","text/event-stream").contentType("application/json")
                .content("""
                        {"jsonrpc":"2.0","method":"initialize","id":1,"params":{"protocolVersion":"2025-11-25",
                        "capabilities":{},"clientInfo":{"name":"local","version":"1"}}}
                        """)).andExpect(status().isOk()).andExpect(jsonPath("$.result.serverInfo.name").value("Example"));
    }

    private final String callback="http://127.0.0.1:8765/callback";
    // RFC 7636's published example is a reproducible PKCE test vector.
    private final String verifier="dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    private final String challenge="E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";
    @Autowired tools.jackson.databind.ObjectMapper json;

    Member browser() { return browser(owner); }

    Member secondOwner() {
        db.update("INSERT INTO platform.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",other,other+"@example.test");
        return browser(other); // Give each participant an independent session.
    }

    Member browser(UUID owner) {
        var id=UUID.randomUUID();
        db.update("INSERT INTO platform.access_grants(id,user_id,kind,method) VALUES (?,?,'BROWSER','password')",id,owner);
        return new Member(owner,id);
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req,Member user) {
        // This lab shares a Spring context with earlier suites. Give each synthetic browser
        // its own peer address so unrelated tests do not exhaust the real per-IP allowance.
        return req.with(request->{
            request.setRemoteAddr("2001:db8::"+user.grant().toString().substring(0,4));
            return request;
        }).header("Host",site.host).with(authentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of())));
    }

    MockHttpServletRequestBuilder start(Member user,String scope,String callback,String resource) {
        return as(get("/oauth2/authorize"),user).queryParam("response_type","code").queryParam("client_id","local-lab")
                .queryParam("redirect_uri",callback).queryParam("scope",scope).queryParam("state","example-browser-state")
                .queryParam("resource",resource).queryParam("code_challenge",challenge).queryParam("code_challenge_method","S256");
    }

    String parameter(String location,String name) {
        var params=org.springframework.web.util.UriComponentsBuilder.fromUriString(location).build().getQueryParams();
        return java.net.URLDecoder.decode(Objects.requireNonNull(params.getFirst(name)),java.nio.charset.StandardCharsets.UTF_8);
    }

    MockHttpServletRequestBuilder consent(Member user,String state,String scope) {
        return as(post("/oauth2/authorize"),user).contentType("application/x-www-form-urlencoded")
                .header("Origin",site.issuer).formField("client_id","local-lab").formField("state",state)
                .formField("scope",scope.split(" ")).with(csrf());
    }

    String code(Member user,String scope) throws Exception {
        String review=mvc.perform(start(user,scope,callback,site.resource)).andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(review).startsWith(site.issuer+"/account/connect?");
        String state=parameter(review,"state");
        mvc.perform(as(get("/api/v1/me/connections/approval"),user).queryParam("state",state))
                .andExpect(status().isOk()).andExpect(jsonPath("$.client").value("local-lab"));
        String redirect=mvc.perform(consent(user,state,scope)).andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(redirect).startsWith(callback+"?code=");
        mvc.perform(consent(user,state,scope)).andExpect(status().isForbidden()); // Successful consent is single use.
        return parameter(redirect,"code");
    }

    MockHttpServletRequestBuilder exchange(String value,boolean refresh,String resource) {
        var request=post("/oauth2/token").header("Host",site.host).contentType("application/x-www-form-urlencoded")
                .with(httpBasic("local-lab","synthetic-client-fixture")).formField("resource",resource);
        return refresh ? request.formField("grant_type","refresh_token").formField("refresh_token",value)
                : request.formField("grant_type","authorization_code").formField("code",value)
                    .formField("code_verifier",verifier).formField("redirect_uri",callback);
    }

    tools.jackson.databind.JsonNode tokens(String value,boolean refresh) throws Exception {
        var response=mvc.perform(exchange(value,refresh,site.resource)).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    @Test
    void consentPkceRefreshAndDisconnect() throws Exception {
        var user=browser();
        mvc.perform(get("/.well-known/oauth-authorization-server").header("Host",site.host))
                .andExpect(status().isOk()).andExpect(jsonPath("$.issuer").value(site.issuer));
        mvc.perform(start(user,"profile:read","http://127.0.0.1:8766/callback",site.resource)).andExpect(status().isBadRequest());
        mvc.perform(start(user,"profile:read",callback,"https://elsewhere.test")).andExpect(status().isBadRequest());
        mvc.perform(start(user,"admin",callback,site.resource)).andExpect(status().isBadRequest());
        String issued=code(user,"profile:read");
        mvc.perform(exchange(issued,false,"https://elsewhere.test")).andExpect(status().isBadRequest());
        var first=tokens(issued,false);
        var access=decoder.decode(first.get("access_token").asString());
        assertThat(access.getSubject()).isEqualTo(owner.toString());
        var refresh=first.get("refresh_token").asString();
        var next=tokens(refresh,true);
        assertThat(next.get("refresh_token").asString()).isNotEqualTo(refresh);
        mvc.perform(exchange(refresh,true,site.resource)).andExpect(status().isBadRequest());
        db.update("DELETE FROM platform.access_grants WHERE id=?",UUID.fromString(access.getClaimAsString("grant")));
        assertThatThrownBy(()->decoder.decode(next.get("access_token").asString())).isInstanceOf(JwtException.class);
        mvc.perform(exchange(next.get("refresh_token").asString(),true,site.resource)).andExpect(status().isBadRequest());
    }

    @Test
    void consentCannotMoveBetweenBrowsersOrOutliveItsState() throws Exception {
        var user=browser();
        String redirect=mvc.perform(start(user,"profile:read",callback,site.resource))
                .andReturn().getResponse().getRedirectedUrl();
        String state=parameter(redirect,"state");
        mvc.perform(consent(browser(),state,"profile:read")).andExpect(status().isForbidden());
        mvc.perform(consent(user,state,"profile:read").with(req->{req.removeParameter("_csrf");return req;}))
                .andExpect(status().isForbidden());
        db.update("UPDATE oauth2_authorization SET pending_until=now() WHERE browser=?",user.grant());
        mvc.perform(consent(user,state,"profile:read")).andExpect(status().isForbidden());
    }

    @Test
    void pkceVerifierAndCodeReplayAreCheckedBySpring() throws Exception {
        var user=browser();
        String issued=code(user,"profile:read");
        mvc.perform(exchange(issued,false,site.resource).with(req->{
            req.setParameter("code_verifier","A".repeat(43));
            return req;
        })).andExpect(status().isBadRequest());
        String singleUse=code(user,"profile:read");
        tokens(singleUse,false);
        mvc.perform(exchange(singleUse,false,site.resource)).andExpect(status().isBadRequest());
    }

    @Test
    void denialDoesNotIssueAnAuthorizationCode() throws Exception {
        var user=browser();
        var redirect=mvc.perform(start(user,"profile:read",callback,site.resource)).andReturn().getResponse().getRedirectedUrl();
        String state=parameter(redirect,"state");
        var declined=mvc.perform(as(post("/oauth2/authorize"),user).header("Origin",site.issuer)
                .contentType("application/x-www-form-urlencoded").formField("client_id","local-lab")
                .formField("state",state).with(csrf())).andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(parameter(declined,"error")).isEqualTo("access_denied");
        mvc.perform(consent(user,state,"profile:read")).andExpect(status().isForbidden());
    }

    /** Drive actual MCP JSON-RPC, so the test catches transport and serialization mistakes too. */
    tools.jackson.databind.JsonNode rpc(String bearer,String method,Map<String,Object> params) throws Exception {
        String body=json.writeValueAsString(Map.of("jsonrpc","2.0","method",method,"params",params,"id",1));
        var response=mvc.perform(post("/mcp").header("Host",site.host).header("Authorization","Bearer "+bearer)
                .header("MCP-Protocol-Version","2025-11-25").accept("application/json","text/event-stream")
                .contentType("application/json").content(body)).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("result");
    }

    tools.jackson.databind.JsonNode call(String token,String tool,Map<String,Object> args) throws Exception {
        return rpc(token,"tools/call",Map.of("name",tool,"arguments",args));
    }

    @Test
    void readToolsRevealOnlyWebsiteFields() throws Exception {
        String bearer=tokens(code(browser(),"profile:read"),false).get("access_token").asString();
        var tools=rpc(bearer,"tools/list",Map.of()).path("tools").toString();
        assertThat(tools).contains("get_my_status","check_handle","get_my_cv","update_my_cv","list_cv_themes","request_publish","request_unpublish").doesNotContain("webmail","admin_");
        var status=call(bearer,"get_my_status",Map.of()).path("structuredContent");
        assertThat(status.propertyNames()).containsExactlyInAnyOrder("status","handle","mode","dns","published");
        assertThat(status.path("status").asString()).isEqualTo("UNCLAIMED");
        var check=call(bearer,"check_handle",Map.of("handle","My-Project")).path("structuredContent");
        assertThat(check.path("handle").asString()).isEqualTo("my-project");
        assertThat(check.toString()).doesNotContain(owner.toString(),"@");
        assertThat(call(bearer,"get_my_status",Map.of("owner",owner)).path("isError").asBoolean()).isTrue(); // SDK checks extra fields first.
    }

    /** Exercise the same authorization flow for reads, writes and requests. */
    String connect(Member user,String scope) throws Exception {
        return tokens(code(user,scope),false).get("access_token").asString();
    }

    /** C09. Two tabs and one scoped tool all loaded the same empty draft before any writes. */
    @Test
    void browserTabsAndMcpCompeteForTheSameRevision() throws Exception {
        var user=browser();
        var writer=connect(user,"profile:write");
        var ready=new java.util.concurrent.CountDownLatch(3);
        var start=new java.util.concurrent.CountDownLatch(1);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(3)) {
            var writes=List.of("First tab","Second tab","Connected client").stream().map(label->pool.submit(()->{
                var input=Map.<String,Object>of("expectedRevision",0,"document",Map.of("schemaVersion",1,
                        "personal",Map.of("headline",label)));
                ready.countDown(); // All callers have made their own edits to revision zero.
                start.await();
                if(label.equals("Connected client")) {
                    var result=call(writer,"update_my_cv",input);
                    if(result.has("structuredContent")) {
                        assertThat(result.path("structuredContent").path("revision").asInt()).isOne();
                        return label;
                    }
                    assertThat(result.toString()).contains("VERSION_CONFLICT","latestRevision");
                    return "";
                }
                var response=mvc.perform(as(put("/api/v1/me/cv"),user).header("Origin",site.issuer)
                        .with(csrf().asHeader()).session(new org.springframework.mock.web.MockHttpSession())
                        .contentType("application/json").content(json.writeValueAsBytes(input)))
                        .andReturn().getResponse();
                if(response.getStatus()==200) return label;
                assertThat(response.getStatus()).isEqualTo(409);
                assertThat(json.readTree(response.getContentAsByteArray()).path("latestRevision").asInt()).isOne();
                return "";
            })).toList();
            try {
                assertThat(ready.await(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown(); // Release other threads even if the readiness assertion fails.
            }
            var winners=new java.util.ArrayList<String>();
            for(var write:writes) {
                String result=write.get(20,java.util.concurrent.TimeUnit.SECONDS);
                if(!result.isEmpty()) winners.add(result);
            }
            assertThat(winners).hasSize(1);
            mvc.perform(as(get("/api/v1/me/cv"),user)).andExpect(jsonPath("$.revision").value(1))
                    .andExpect(jsonPath("$.document.personal.headline").value(winners.getFirst()));
        }
    }

    @Test
    void privateDraftRequiresNewConsentAndCannotOverwriteAnotherRevision() throws Exception {
        var user=browser();
        var read=connect(user,"profile:read");
        var input=Map.<String,Object>of("expectedRevision",0,"document",Map.of("schemaVersion",1,
                "personal",Map.of("headline","Synthetic CV")));
        assertThat(call(read,"update_my_cv",input).toString()).contains("INSUFFICIENT_SCOPE");
        var write=connect(user,"profile:write");
        // Discovery returns only the four stable choices. A write-only client cannot use read tools.
        var choices=call(read,"list_cv_themes",Map.of()).path("structuredContent").path("themes");
        assertThat(choices.size()).isEqualTo(4);
        assertThat(choices.toString()).contains("classic","modern","editorial","compact","description");
        assertThat(call(write,"list_cv_themes",Map.of()).toString()).contains("INSUFFICIENT_SCOPE");
        assertThat(call(write,"get_my_cv",Map.of()).toString()).contains("INSUFFICIENT_SCOPE");
        assertThat(call(write,"update_my_cv",input).path("structuredContent").path("revision").asInt()).isOne();
        assertThat(call(write,"update_my_cv",input).toString()).contains("VERSION_CONFLICT","latestRevision");
        assertThat(call(read,"get_my_cv",Map.of()).toString()).contains("Synthetic CV");
        // A browser that loaded revision zero before the MCP write must review the saved revision.
        mvc.perform(as(put("/api/v1/me/cv"),user).header("Origin",site.issuer).with(csrf().asHeader())
                .session(new org.springframework.mock.web.MockHttpSession()).contentType("application/json")
                .content(json.writeValueAsBytes(input))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.latestRevision").value(1));
        db.update("UPDATE oauth2_authorization SET cv_consent=false WHERE principal_name=?",user.owner().toString());
        assertThat(call(read,"get_my_cv",Map.of()).toString()).contains("RECONNECT_REQUIRED").doesNotContain("Synthetic CV");
    }

    @Test
    void claimChecksScopeInputAndAuthenticatedOwner() throws Exception {
        var user=browser();
        var name=Map.<String,Object>of("handle","mcp-example");
        var read=connect(user,"profile:read"); // A connected client can still lack write permission.
        assertThat(call(read,"claim_handle",name).toString()).contains("INSUFFICIENT_SCOPE");
        var writer=connect(user,"handle:claim");
        assertThat(call(writer,"get_my_status",Map.of()).toString()).contains("INSUFFICIENT_SCOPE");
        assertThat(call(writer,"claim_handle",Map.of("owner",other,"handle","mcp-example")).path("isError").asBoolean()).isTrue();
        assertThat(call(writer,"claim_handle",Map.of("handle",12)).path("isError").asBoolean()).isTrue();
        assertThat(call(writer,"claim_handle",Map.of("handle","bad.name")).toString()).contains("INVALID_HANDLE");
        assertThat(call(writer,"check_handle",name).path("structuredContent").path("available").asBoolean()).isTrue();
        var result=call(writer,"claim_handle",name).path("structuredContent");
        assertThat(result.path("handle").asString()).isEqualTo("mcp-example");
        assertThat(result.path("published").asBoolean()).isFalse();
        assertThat(call(read,"get_my_status",Map.of()).toString()).contains("mcp-example"); // Same account.
        assertThat(call(connect(secondOwner(),"profile:read"),"get_my_status",Map.of()).toString())
                .contains("UNCLAIMED").doesNotContain("mcp-example"); // Another account sees no address.
    }

    @Test
    void twoClientsCompeteForOneHandle() throws Exception {
        var first=connect(browser(),"handle:claim");
        var second=connect(secondOwner(),"handle:claim");
        var name=Map.<String,Object>of("handle","mcp-race");
        var start=new java.util.concurrent.CountDownLatch(1); // Release both tasks together.
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var tasks=List.of(first,second).stream().map(bearer->pool.submit(()->{
                start.await(); // Threads share only the candidate name.
                return call(bearer,"claim_handle",name);
            })).toList();
            start.countDown();
            var results=List.of(tasks.get(0).get(),tasks.get(1).get()); // Propagate task failures.
            assertThat(results).filteredOn(result->result.has("structuredContent")).hasSize(1);
            assertThat(results).filteredOn(result->result.toString().contains("HANDLE_TAKEN")).hasSize(1);
        }
    }

    // A real scoped token proposes the change. Only a browser with CSRF proof can decide it.
    @Test
    void publicationRequiresOneLiveProposalAndMatchingReview() throws Exception {
        var user=browser();
        db.update("INSERT INTO platform.handles(user_id,handle) VALUES (?,'mcp-cv')",owner);
        String writer=connect(user,"profile:write");
        var document=Map.of("schemaVersion",1,"personal",Map.of("fullName","Alex","summary","Visible"),
                "settings",Map.of("publicFields",List.of("personal.fullName","personal.summary")));
        assertThat(call(writer,"update_my_cv",Map.of("expectedRevision",0,"document",document)).toString()).contains("revision");
        assertThat(call(writer,"request_publish",Map.of()).toString()).contains("INSUFFICIENT_SCOPE");
        var client=connect(user,"publish:request");
        var key=db.queryForObject("SELECT publication_key FROM platform.handles WHERE user_id=?",UUID.class,owner);
        var result=call(client,"request_publish",Map.of());
        assertThat(result.toString()).contains("public-sharing").doesNotContain("Alex",key.toString(),owner.toString());
        String id=result.path("structuredContent").path("id").asString();
        assertThat(call(client,"request_publish",Map.of()).toString()).contains("REQUEST_PENDING");
        mvc.perform(as(get("/api/v1/me/cv/preview"),user)).andExpect(jsonPath("$.pending.id").value(id))
                .andExpect(jsonPath("$.target.published").value(false));
        var body=Map.of("requestId",id,"key",key,"expectedRevision",1,"confirmed",true);
        mvc.perform(publicationDecision(user,"unpublish",body)).andExpect(status().isConflict());
        mvc.perform(publicationDecision(user,"publish",body).with(csrf().asHeader().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(publicationDecision(user,"publish",body)).andExpect(status().isOk()).andExpect(jsonPath("$.published").value(true));
        mvc.perform(publicationDecision(user,"publish",body)).andExpect(status().isConflict());

        // A withdrawal is bound to that publication, even if a client later edits the private draft.
        var next=db.queryForObject("SELECT publication_key FROM platform.handles WHERE user_id=?",UUID.class,owner);
        var cancel=call(client,"request_unpublish",Map.of()).path("structuredContent").path("id").asString();
        mvc.perform(publicationDecision(secondOwner(),"decline",Map.of("id",cancel))).andExpect(status().isConflict());
        mvc.perform(publicationDecision(user,"decline",Map.of("id",cancel))).andExpect(status().isNoContent());
        mvc.perform(publicationDecision(user,"unpublish",Map.of("requestId",cancel,"key",next,"confirmed",true)))
                .andExpect(status().isConflict());
        var expired=call(client,"request_unpublish",Map.of()).path("structuredContent").path("id").asString();
        db.update("UPDATE platform.mcp_publish_requests SET expires_at=now() WHERE user_id=?",owner);
        mvc.perform(publicationDecision(user,"unpublish",Map.of("requestId",expired,"key",next,"confirmed",true)))
                .andExpect(status().isConflict());
        var revoked=call(client,"request_unpublish",Map.of()).path("structuredContent").path("id").asString();
        db.update("DELETE FROM platform.access_grants WHERE id=(SELECT connection FROM platform.mcp_publish_requests WHERE user_id=?)",owner);
        mvc.perform(publicationDecision(user,"unpublish",Map.of("requestId",revoked,"key",next,"confirmed",true)))
                .andExpect(status().isConflict());
        assertThat(db.queryForObject("SELECT count(*) FROM platform.publications WHERE user_id=?",Integer.class,owner)).isOne();
    }

    private MockHttpServletRequestBuilder publicationDecision(Member user,String action,Map<String,?> body) {
        return as(post("/api/v1/me/cv/"+action),user).header("Origin",site.issuer).contentType("application/json")
                .session(new org.springframework.mock.web.MockHttpSession()).with(csrf().asHeader())
                .content(json.writeValueAsBytes(body));
    }

    private static final String ACTIONS="/api/v1/me/connections/actions";

    String dnsClient(Member user) throws Exception {
        // Only the test zone is populated. No API keys or provider traffic are involved.
        var zone=UUID.nameUUIDFromBytes("simulation/profiles.test".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        db.update("""
                INSERT INTO platform.dns_inventory(scope,capacity) VALUES (?,150)
                ON CONFLICT (singleton) DO UPDATE SET scope=excluded.scope,capacity=150,checked_at=now()
                """,zone);
        db.update("INSERT INTO platform.handles(user_id,handle) VALUES (?,'mcp-dns')",owner);
        return connect(user,"dns:request");
    }

    UUID propose(String bearer) throws Exception {
        var result=call(bearer,"request_domain_change",Map.of("destination","Target.pages.dev"));
        assertThat(result.path("structuredContent").path("destination").asString("")).isEqualTo("target.pages.dev");
        return UUID.fromString(result.path("structuredContent").path("id").asString());
    }

    MockHttpServletRequestBuilder decision(Member user,UUID id,String jsonBody) {
        return as(post(ACTIONS+"/"+id),user).header("Origin",site.issuer).contentType("application/json")
                .session(new org.springframework.mock.web.MockHttpSession()).with(csrf().asHeader()).content(jsonBody);
    }

    void recent(Member user) {
        db.update("UPDATE platform.access_grants SET reauthenticated_at=now() WHERE id=?",user.grant());
    }

    @Test
    void onlyOneRecentOwnerCanQueueTheExactReviewedChange() throws Exception {
        var user=browser();
        var otherUser=secondOwner();
        var client=dnsClient(user);
        assertThat(call(client,"request_domain_change",Map.of("destination","127.0.0.1")).toString()).contains("INVALID_DNS");
        var id=propose(client);
        assertThat(call(client,"request_domain_change",Map.of("destination","8.8.8.8")).toString()).contains("REQUEST_PENDING");
        mvc.perform(as(get(ACTIONS),user)).andExpect(status().isOk()).andExpect(jsonPath("$[0].destination").value("target.pages.dev"));
        mvc.perform(as(get(ACTIONS),otherUser)).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        String approve="{\"confirmed\":true}";
        recent(otherUser);
        mvc.perform(decision(otherUser,id,approve)).andExpect(status().isConflict());
        mvc.perform(decision(user,id,approve)).andExpect(status().isPreconditionRequired());
        recent(user);
        mvc.perform(decision(user,id,"{\"confirmed\":true,\"destination\":\"8.8.8.8\"}")).andExpect(status().isBadRequest());
        mvc.perform(decision(user,id,approve).with(csrf().asHeader().useInvalidToken())).andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT revision FROM platform.handles WHERE user_id=?",Long.class,owner)).isOne();
        mvc.perform(decision(user,id,approve)).andExpect(status().isAccepted()).andExpect(jsonPath("$.revision").value(2));
        mvc.perform(decision(user,id,approve)).andExpect(status().isConflict()); // The first decision consumed the ID.
        assertThat(db.queryForObject("""
                SELECT lower(j.target->>'cname') FROM platform.dns_jobs j JOIN platform.handles h ON h.id=j.handle_id
                WHERE h.user_id=?
                """,String.class,owner)).isEqualTo("target.pages.dev");
    }

    @Test
    void cancelExpiryRevisionScopeAndRevocationAllPreventExecution() throws Exception {
        var user=browser();
        var client=dnsClient(user);
        String approve="{\"confirmed\":true}";
        recent(user);
        var cancelled=propose(client);
        mvc.perform(decision(user,cancelled,"{\"confirmed\":false}")).andExpect(status().isNoContent());
        mvc.perform(decision(user,cancelled,approve)).andExpect(status().isConflict());
        var expired=propose(client);
        db.update("UPDATE platform.mcp_dns_requests SET expires_at=now() WHERE id=?",expired);
        mvc.perform(decision(user,expired,approve)).andExpect(status().isConflict());
        var stale=propose(client);
        db.update("UPDATE platform.handles SET revision=revision+1 WHERE user_id=?",owner);
        mvc.perform(decision(user,stale,approve)).andExpect(status().isConflict());
        var pending=propose(client);
        var original=UUID.fromString(decoder.decode(client).getClaimAsString("grant"));
        connect(user,"dns:request"); // A second connection must never authorize the first one's request.
        db.update("UPDATE oauth2_authorization SET authorized_scopes='profile:read' WHERE connection=?",original);
        mvc.perform(decision(user,pending,approve)).andExpect(status().isConflict());
        assertThatThrownBy(()->decoder.decode(client)).isInstanceOf(JwtException.class); // The old scope was withdrawn.
        db.update("DELETE FROM platform.access_grants WHERE id=?",original);
        mvc.perform(decision(user,pending,approve)).andExpect(status().isConflict());
        assertThat(db.queryForObject("SELECT count(*) FROM platform.mcp_dns_requests WHERE id=?",Integer.class,pending)).isZero();
    }

    @Test
    void settingsReturnOnlySafeConnectionDetailsAndPrivateApisRejectBearers() throws Exception {
        var user=browser();
        var token=connect(user,"profile:read handle:claim");
        mvc.perform(as(get("/api/v1/me/connections"),user)).andExpect(status().isOk())
                .andExpect(jsonPath("$.resource").value(site.resource)).andExpect(jsonPath("$.client").value("local-lab"));
        var settings=mvc.perform(as(get("/api/v1/auth/me"),user)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(settings).contains("permissions","local-lab","expiresAt","handle:claim").doesNotContain(token);
        for (String path:List.of("/api/v1/me/mail","/api/v1/me/connections","/api/v1/auth/me")) {
            mvc.perform(get(path).header("Host",site.host).header("Authorization","Bearer "+token))
                    .andExpect(status().is4xxClientError()); // OAuth alone cannot open the dashboard.
        }
        var admin=post("/api/v1/admin/handles/"+UUID.randomUUID()+"/suspend");
        mvc.perform(admin.header("Host",site.host).header("Authorization","Bearer "+token))
                .andExpect(status().isForbidden()); // No administrative scope exists.
    }

    @Test
    void emergencyPauseKeepsReadToolsAndRejectsNewClaims() throws Exception {
        var bearer=connect(browser(),"profile:read handle:claim");
        try {
            db.update("UPDATE platform.controls SET hold_mcp=true");
            assertThat(call(bearer,"get_my_status",Map.of()).toString()).contains("UNCLAIMED");
            assertThat(call(bearer,"claim_handle",Map.of("handle","paused")).toString()).contains("WRITES_PAUSED");
        } finally { db.update("UPDATE platform.controls SET hold_mcp=false"); }
    }
}
