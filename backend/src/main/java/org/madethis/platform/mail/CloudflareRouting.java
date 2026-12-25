/*
 * Only the production server may access the configured account and zone.
 * The address inventory is account-wide. The rules belong to one zone.
 * An exact literal recipient and a single Worker action identify our rule.
 * Refuse incomplete pagination and missing identifiers before changing state.
 * Bounded reads, no redirects and a shared backoff protect credentials and capacity.
 * Never put a provider body, a private address or the bearer token in a failure.
 */
package org.madethis.platform.mail;

import java.util.*;
import java.net.http.HttpClient;
import java.time.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.*;

@Component
@ConditionalOnProperty(name="APP_ENV",havingValue="production")
class CloudflareRouting implements RoutingProvider {
    private final String rules,addresses,token,worker;
    private final ObjectMapper json;
    private final RestClient client;
    private Instant pause = Instant.EPOCH; // Respect throttling across separate jobs.
    private final Deque<Instant> calls = new ArrayDeque<>();

    @Autowired
    CloudflareRouting(Environment env,ObjectMapper json) { this(env,json,transport()); }

    private static RestClient transport() {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory).build();
    }

    CloudflareRouting(Environment env,ObjectMapper json,RestClient client) {
        this.client = client;
        this.json = json;
        boolean enabled = "production".equals(env.getProperty("APP_ENV")) && "true".equals(env.getProperty("EMAIL_ROUTING_ENABLED"));
        token = enabled ? env.getProperty("CF_EMAIL_ROUTING_TOKEN","") : "";
        worker = env.getProperty("MAIL_WORKER_NAME","");
        var account = env.getProperty("CF_ACCOUNT_ID","");
        var zone = env.getProperty("CF_ZONE_ID","");
        if (enabled && (token.isBlank() || !worker.matches("[a-z0-9-]{1,63}") || !valid(account) || !valid(zone)))
            throw new IllegalStateException("Routing configuration incomplete");
        String base = "https://api.cloudflare.com/client/v4/";
        addresses = base+"accounts/"+account+"/email/routing/addresses";
        rules = base+"zones/"+zone+"/email/routing/rules";
    }

    private boolean valid(String id) { return id!=null && id.matches("[a-f0-9]{32}"); }

    private synchronized JsonNode call(HttpMethod verb,String path,Object data) {
        Instant now = Instant.now();
        while (!calls.isEmpty() && calls.getFirst().isBefore(now.minusSeconds(300))) calls.removeFirst();
        if (token.isBlank() || now.isBefore(pause) || calls.size()>=300) throw unavailable();
        calls.add(now);
        try {
            var request = client.method(verb).uri(path).headers(h -> h.setBearerAuth(token));
            if (data!=null) request.contentType(MediaType.APPLICATION_JSON).body(data);
            return request.exchange((req,res) -> {
                if (res.getStatusCode().value()==429) {
                    long wait = 60;
                    try { wait = Math.clamp(Long.parseLong(res.getHeaders().getFirst("Retry-After")),1,2678400); }
                    catch (NumberFormatException missing) { /* Use the conservative default. */ }
                    pause = Instant.now().plusSeconds(wait);
                }
                if (!res.getStatusCode().is2xxSuccessful()) throw unavailable();
                byte[] body = res.getBody().readNBytes(524289); // One extra byte catches truncation.
                if (body.length>524288) throw unavailable();
                var doc = json.readTree(body);
                if (!doc.path("success").asBoolean(false)) throw unavailable();
                return doc;
            });
        } catch (RuntimeException failure) { throw unavailable(); }
    }

    private static Mailbox.Problem unavailable() { return new Mailbox.Problem("ROUTING_UNAVAILABLE"); }

    private List<Entry> all(boolean rule) {
        var doc = call(HttpMethod.GET,(rule ? rules : addresses)+"?per_page=200",null);
        var rows = doc.path("result");
        var info = doc.path("result_info");
        if (!rows.isArray() || rows.size()>200 || info.path("total_count").asInt(-1)!=rows.size()
                || info.path("total_pages").asInt(1)>1) throw unavailable();
        var entries = new ArrayList<Entry>();
        for (var row : rows) {
            String id = row.path("id").asString("");
            if (!valid(id)) throw unavailable();
            if (!rule) {
                String email = row.path("email").asString("");
                if (email.isBlank()) throw unavailable();
                entries.add(new Entry(id,email,"",row.hasNonNull("verified") && !row.path("verified").asString("").isBlank()));
                continue;
            }
            var match = row.path("matchers");
            var actions = row.path("actions");
            var m = match.path(0);
            var a = actions.path(0);
            boolean exact = match.size()==1 && "to".equals(m.path("field").asString(""))
                    && "literal".equals(m.path("type").asString(""));
            boolean ours = exact && actions.size()==1 && "worker".equals(a.path("type").asString(""))
                    && a.path("value").size()==1 && worker.equals(a.path("value").path(0).asString(""));
            // Retain nonmatching rules in the capacity count without treating them as managed.
            entries.add(new Entry(id,exact ? m.path("value").asString("") : "",ours ? row.path("name").asString("") : "",
                    ours && row.path("enabled").asBoolean(false)));
        }
        return entries;
    }

    public Snapshot list() { return new Snapshot(all(false),all(true)); }

    public String request(String destination) {
        var result = call(HttpMethod.POST,addresses,Map.of("email",destination)).path("result");
        String id = result.path("id").asString("");
        if (!valid(id) || !destination.equalsIgnoreCase(result.path("email").asString(""))) throw unavailable();
        return id;
    }

    public void create(String recipient,String marker) {
        call(HttpMethod.POST,rules,Map.of("name",marker,"enabled",true,
                "matchers",List.of(Map.of("type","literal","field","to","value",recipient)),
                "actions",List.of(Map.of("type","worker","value",List.of(worker)))));
    }

    public void remove(String id,boolean rule) {
        if (!valid(id)) throw unavailable(); // Only exact known provider IDs may enter the URL path.
        call(HttpMethod.DELETE,(rule ? rules : addresses)+"/"+id,null);
    }
}
