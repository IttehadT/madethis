/*
 * Exercise Cloudflare's HTTP contract without opening a network connection.
 * Spring's mock server intercepts calls on this particular RestClient builder.
 * All IDs, credentials and replies below are fixtures.
 * Check the fixed zone path, DNS-only changes and provider-assigned identity.
 * Refuse incomplete lists, rate-limit responses and missing authorization.
 * A live canary still belongs to the owner during deployment checks.
 */
package org.madethis.platform.dns;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import org.junit.jupiter.api.Test; // One independent mock server per test instance.
import org.springframework.http.*; // Check methods and response status.
import org.springframework.mock.env.MockEnvironment; // Synthetic server configuration.
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper; // Parse the same envelope as the real adapter.

class CloudflareDnsProviderTest {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final String zone = "1".repeat(32);
    private final String id = "2".repeat(32);
    private final String base = "https://api.cloudflare.com/client/v4/zones/"+zone+"/dns_records";
    private final MockEnvironment env = new MockEnvironment().withProperty("APP_ENV","production")
            .withProperty("DNS_ENABLED","true").withProperty("CF_ZONE_ID",zone).withProperty("CF_DNS_TOKEN","fixture");
    private final CloudflareDnsProvider cloud = new CloudflareDnsProvider(env,new JsonMapper(),builder.build());

    @Test
    void fixedZoneReadsAndWritesOnlyDnsRecords() {
        String record = """
                {"id":"%s","name":"dev.profiles.test","type":"CNAME","content":"pages.github.io",
                 "proxied":false,"comment":"fixture"}
                """.formatted(id);
        String reply = "{\"success\":true,\"result\":"+record+"}";
        server.expect(requestTo(base+"?per_page=201")).andExpect(header("Authorization","Bearer fixture"))
                .andRespond(withSuccess("{\"success\":true,\"result_info\":{\"total_count\":1,\"count\":1},\"result\":["
                        +record+"]}",MediaType.APPLICATION_JSON));
        server.expect(requestTo(base)).andExpect(method(HttpMethod.POST)).andExpect(jsonPath("$.proxied").value(false))
                .andExpect(jsonPath("$.comment").value("fixture")).andRespond(withSuccess(reply,MediaType.APPLICATION_JSON));
        server.expect(requestTo(base+"/"+id)).andExpect(method(HttpMethod.PATCH))
                .andRespond(withSuccess(reply,MediaType.APPLICATION_JSON));
        server.expect(requestTo(base+"/"+id)).andExpect(method(HttpMethod.DELETE))
                .andRespond(withSuccess(reply,MediaType.APPLICATION_JSON));
        var row = cloud.list().getFirst(); // ID came from the provider snapshot.
        assertThat(row.id()).isEqualTo(id);
        cloud.create(row);
        cloud.update(row);
        cloud.delete(row);
        server.verify(); // All four expected requests must have been consumed.
    }

    @Test
    void incompletePagesAreNeverInterpretedAsAbsence() {
        server.expect(requestTo(base+"?per_page=201")).andRespond(withSuccess("""
                {"success":true,"result":[],"result_info":{"count":0,"total_count":1}}
                """,MediaType.APPLICATION_JSON));
        assertThatThrownBy(cloud::list).hasMessage("DNS_UNCERTAIN");
        server.verify();
    }

    @Test
    void respectsBackoffAndDisablesLocalCredentials() {
        server.expect(requestTo(base+"?per_page=201")).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After","120"));
        assertThatThrownBy(cloud::list).isInstanceOfSatisfying(DnsProvider.Failure.class,
                issue -> assertThat(issue.delay).isEqualTo(120));
        assertThatThrownBy(cloud::list).hasMessage("PROVIDER_BUSY"); // Second call never hits the mock.
        env.setProperty("APP_ENV","local");
        var disabled = new CloudflareDnsProvider(env,new JsonMapper(),builder.build());
        assertThatThrownBy(disabled::list).hasMessage("DNS_DISABLED");
        server.verify();
    }
}
