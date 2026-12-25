/*
 * A mock HTTP server handles only this RestClient instance.
 * Synthetic identifiers let us check the exact account and zone paths.
 * A literal match and one Worker action are required for a managed rule.
 * Passing a verification request alone never proves mailbox ownership.
 * An incomplete inventory must stop changes, even when the first page is empty.
 * No hostname is contacted and no credential leaves the test process.
 */
package org.madethis.platform.mail;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class CloudflareRoutingTest {
    private final String account="1".repeat(32),zone="2".repeat(32),id="3".repeat(32);
    private final String base="https://api.cloudflare.com/client/v4/";
    private final String addresses=base+"accounts/"+account+"/email/routing/addresses";
    private final String rules=base+"zones/"+zone+"/email/routing/rules";
    private final RestClient.Builder builder=RestClient.builder();
    private final MockRestServiceServer server=MockRestServiceServer.bindTo(builder).build();
    private final MockEnvironment env=new MockEnvironment().withProperty("APP_ENV","production")
            .withProperty("CF_ACCOUNT_ID",account).withProperty("CF_ZONE_ID",zone)
            .withProperty("MAIL_WORKER_NAME","inbound").withProperty("CF_EMAIL_ROUTING_TOKEN","fixture")
            .withProperty("EMAIL_ROUTING_ENABLED","true");
    private final CloudflareRouting cloud=new CloudflareRouting(env,new JsonMapper(),builder.build());

    @Test
    void accountVerificationAndZoneRuleUseDifferentPaths() {
        String destination="person@example.org",recipient="sample@profiles.test";
        var row="{\"id\":\""+id+"\",\"email\":\""+destination+"\",\"verified\":null}";
        String list="{\"success\":true,\"result_info\":{\"total_count\":1},\"result\":[";
        // Arrange the invitation, inventory, exact match and two narrowly scoped removals.
        server.expect(requestTo(addresses)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization","Bearer fixture")).andExpect(jsonPath("$.email").value(destination))
                .andRespond(withSuccess("{\"success\":true,\"result\":"+row+"}",MediaType.APPLICATION_JSON));
        server.expect(requestTo(addresses+"?per_page=200")).andRespond(withSuccess(list+row+"]}",MediaType.APPLICATION_JSON));
        var rule="""
                {"id":"%s","name":"owned","enabled":true,
                "matchers":[{"field":"to","type":"literal","value":"%s"}],
                "actions":[{"type":"worker","value":["inbound"]}]}
                """.formatted(id,recipient);
        server.expect(requestTo(rules+"?per_page=200")).andRespond(withSuccess(list+rule+"]}",MediaType.APPLICATION_JSON));
        var ok=withSuccess("{\"success\":true}",MediaType.APPLICATION_JSON);
        server.expect(requestTo(rules)).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.matchers[0].value").value(recipient))
                .andExpect(jsonPath("$.actions[0].value[0]").value("inbound")).andRespond(ok);
        for (var path:java.util.List.of(rules,addresses)) {
            server.expect(requestTo(path+"/"+id)).andExpect(method(HttpMethod.DELETE)).andRespond(ok);
        }

        assertThat(cloud.request(destination)).isEqualTo(id);
        var inventory=cloud.list();
        assertThat(inventory.destinations().getFirst().verified()).isFalse();
        assertThat(inventory.rules().getFirst().marker()).isEqualTo("owned");
        cloud.create(recipient,"owned");
        cloud.remove(id,true);
        cloud.remove(id,false);
        server.verify(); // An unexpected extra call also fails this test.
    }

    @Test
    void truncatedInventoryCannotAuthorizeCleanup() {
        server.expect(requestTo(addresses+"?per_page=200")).andRespond(withSuccess("""
                {"success":true,"result_info":{"total_count":1},"result":[]}
                """,MediaType.APPLICATION_JSON));
        assertThatThrownBy(cloud::list).hasMessage("ROUTING_UNAVAILABLE");
        server.verify();
    }
}
