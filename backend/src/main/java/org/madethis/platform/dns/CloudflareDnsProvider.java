/*
 * Contact one configured Cloudflare zone from the production server only.
 * Only the fixed API origin receives the server's zone-scoped bearer token.
 * DNS destinations are JSON values. They never become request URLs.
 * Read the whole small zone to find collisions and measure capacity.
 * Reject incomplete responses rather than guessing that records are absent.
 * Write DNS-only entries and keep the claim marker in a provider comment.
 * The queue owns retries. A network error after a write requires a new read.
 */
package org.madethis.platform.dns;

import java.net.http.HttpClient; // Fixed connection deadline and disabled redirects.
import java.time.*; // Bound calls and honor provider delays.
import java.util.*; // Typed inventory and request fields.
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment; // Read server-only configuration.
import org.springframework.http.*; // HTTP verbs, status, content type and headers.
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient; // Spring's synchronous transport.
import tools.jackson.databind.JsonNode; // Inspect the response envelope before using the result.
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name="APP_ENV",havingValue="production")
class CloudflareDnsProvider implements DnsProvider {
    private final RestClient client;
    private final ObjectMapper json;
    private final String collection;
    private final String token;
    private Instant paused = Instant.EPOCH; // Back off across all jobs on this server.
    private final Deque<Instant> recent = new ArrayDeque<>(); // Bound our share of the provider budget.

    @Autowired
    CloudflareDnsProvider(Environment env, ObjectMapper json) {
        this(env,json,transport());
    }

    CloudflareDnsProvider(Environment env, ObjectMapper json, RestClient client) {
        this.client = client;
        this.json = json;
        String zone = env.getProperty("CF_ZONE_ID","");
        boolean live = "production".equals(env.getProperty("APP_ENV")) && "true".equals(env.getProperty("DNS_ENABLED"));
        token = live ? env.getProperty("CF_DNS_TOKEN","") : ""; // Discard credentials when disabled.
        if (live && (!zone.matches("[a-f0-9]{32}") || token.isBlank())) throw new IllegalStateException("Missing DNS settings");
        collection = "https://api.cloudflare.com/client/v4/zones/"+zone+"/dns_records";
    }

    private static RestClient transport() {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build(); // Never forward secrets to a redirect.
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory).build();
    }

    // The platform runs one backend process. Cap all provider calls together at 300 per five minutes.
    private synchronized JsonNode request(HttpMethod method, String suffix, Remote body) {
        if (token.isBlank()) throw new Failure("DNS_DISABLED",false,0);
        Instant now = Instant.now();
        while (!recent.isEmpty() && !recent.getFirst().isAfter(now.minusSeconds(300))) recent.removeFirst();
        if (recent.size()>=300) paused = later(paused,recent.getFirst().plusSeconds(300));
        if (now.isBefore(paused)) throw new Failure("PROVIDER_BUSY",true,Duration.between(now,paused).toSeconds()+1);
        recent.addLast(now);
        try {
            var request = client.method(method).uri(collection+suffix).headers(h -> h.setBearerAuth(token));
            if (body!=null) {
                // TXT values are one simple hexadecimal string. Quote once for the provider's DNS format.
                String value = body.type().equals("TXT") ? "\""+body.value()+"\"" : body.value();
                request.contentType(MediaType.APPLICATION_JSON).body(Map.of("type",body.type(),"name",body.name(),
                        "content",value,"proxied",false,"ttl",1,"comment",body.marker()));
            }
            return request.exchange((out,response) -> {
                var status = response.getStatusCode();
                if (status.value()==429) {
                    long seconds = delay(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
                    paused = Instant.now().plusSeconds(seconds); // Honor the same delay for inventory refreshes.
                    throw new Failure("PROVIDER_BUSY",true,seconds);
                }
                if (!status.is2xxSuccessful()) {
                    if (status.is5xxServerError()) throw new Failure("DNS_UNCERTAIN",true,1);
                    throw new Failure("PROVIDER_REFUSED",false,0); // Do not expose provider error text.
                }
                byte[] bytes = response.getBody().readNBytes(524289); // Sentinel byte detects oversized responses.
                if (bytes.length>524288) throw uncertain();
                var data = json.readTree(bytes);
                if (!data.path("success").asBoolean(false) || !data.hasNonNull("result")) throw uncertain();
                return data;
            });
        } catch (Failure known) {
            throw known;
        } catch (RuntimeException transportOrDecode) {
            throw uncertain(); // No blind retries or credential-bearing exceptions.
        }
    }

    private static Instant later(Instant first, Instant second) { return first.isAfter(second) ? first : second; }

    private static long delay(String header) {
        try { return Math.clamp(Long.parseLong(header),1,2678400); } // Seconds, bounded at 31 days.
        catch (NumberFormatException malformed) { return 60; }
    }

    private static Failure uncertain() { return new Failure("DNS_UNCERTAIN",true,2); }

    public List<Remote> list() {
        var envelope = request(HttpMethod.GET,"?per_page=201",null);
        var rows = envelope.path("result");
        var info = envelope.path("result_info");
        if (!rows.isArray() || rows.size()>200 || rows.size()!=info.path("total_count").asInt(-1)
                || rows.size()!=info.path("count").asInt(-1) || info.path("total_pages").asInt(1)>1) throw uncertain();
        var records = new ArrayList<Remote>();
        var seen = new HashSet<String>();
        for (var row : rows) {
            String id = row.path("id").asString("");
            String name = row.path("name").asString("").toLowerCase(Locale.ROOT);
            String type = row.path("type").asString("");
            if (!id.matches("[a-f0-9]{32}") || !seen.add(id) || name.isEmpty() || type.isEmpty()) throw uncertain();
            String value = row.path("content").asString("");
            if (type.equals("TXT") && value.matches("\"[a-fA-F0-9]{64}\"")) value = value.substring(1,65);
            records.add(new Remote(id,name,type,value,row.path("comment").asString(""),row.path("proxied").asBoolean(false)));
        }
        return List.copyOf(records); // Never infer absence from a partial page.
    }

    private static String path(Remote record) {
        if (!record.id().matches("[a-f0-9]{32}")) throw uncertain(); // No path supplied by a browser.
        return "/"+record.id();
    }

    public void create(Remote record) { request(HttpMethod.POST,"",record); }
    public void update(Remote record) { request(HttpMethod.PATCH,path(record),record); }
    public void delete(Remote record) { request(HttpMethod.DELETE,path(record),null); }
}
