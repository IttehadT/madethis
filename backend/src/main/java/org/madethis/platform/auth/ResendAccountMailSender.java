/*
 * This adapter translates an account notification into one Resend HTTP request.
 * Only a production installation with explicit permission and a key may send.
 * The destination is fixed. A redirect must never carry our credential elsewhere.
 * An opaque idempotency key identifies the submission without revealing the account.
 * A provider may accept a message even when its response never reaches us.
 * We therefore treat timeouts and unexpected replies as uncertain and never retry here.
 * The rest of the application receives only a safe outcome and an optional pause.
 */
package org.madethis.platform.auth; // Internal adapter, outside the public HTTP API.

import java.net.http.HttpClient; // JDK networking provides TLS and redirect controls.
import java.time.Duration; // Express network timeouts in seconds.
import java.util.List; // One recipient in the provider's address array.
import java.util.Map; // Fixed field names for the provider's JSON request.
import java.util.UUID; // Validate the provider's success identifier.

import org.springframework.beans.factory.annotation.Autowired; // Select the production constructor.
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty; // Register only for the intended mode.
import org.springframework.core.env.Environment; // Resolve the private credential outside public config.
import org.springframework.http.HttpHeaders; // Standard header names.
import org.springframework.http.MediaType; // Tell the provider to decode the body as JSON.
import org.springframework.http.client.JdkClientHttpRequestFactory; // Connect Spring's HTTP API to the JDK client.
import org.springframework.stereotype.Component; // Let Spring select the active sender.
import org.springframework.web.client.RestClient; // Issue a single synchronous request.
import tools.jackson.databind.ObjectMapper; // Parse a bounded provider reply using Jackson.

@Component // Local startup never needs a provider credential.
@ConditionalOnProperty(name = "APP_ENV", havingValue = "production")
final class ResendAccountMailSender implements AccountMailSender {
    private final RestClient client; // Shared transport with fixed connection and read deadlines.
    private final ObjectMapper json; // Reuse the application's JSON parser.
    private final String key; // Private to the transport. Never put this value in an error.

    @Autowired // Spring uses this constructor. Tests inject a simulated HTTP transport below.
    ResendAccountMailSender(Environment settings, ObjectMapper json) {
        this(settings, json, transport()); // Build the client without contacting the remote server.
    }

    ResendAccountMailSender(Environment settings, ObjectMapper json, RestClient client) {
        this.client = client; // The mock transport can exercise the actual request and response handling.
        this.json = json; // A missing or malformed success ID must never be reported as acceptance.
        boolean live = "production".equals(settings.getProperty("APP_ENV"))
                && "true".equals(settings.getProperty("ACCOUNT_MAIL_ENABLED")); // Explicit owner switch.
        key = live ? settings.getProperty("RESEND_API_KEY", "") : ""; // Missing configuration fails closed.
    }

    private static RestClient transport() {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)) // Bound connection setup.
                .followRedirects(HttpClient.Redirect.NEVER).build(); // Only send the credential to the fixed URL.
        var factory = new JdkClientHttpRequestFactory(http); // Give Spring the configured JDK client.
        factory.setReadTimeout(Duration.ofSeconds(5)); // Stop waiting for a slow provider.
        return RestClient.builder().requestFactory(factory).build(); // No application-level retries.
    }

    @Override // The service checks this before charging the allowance.
    public boolean enabled() {
        return !key.isBlank(); // The disabled path cannot open an HTTP connection.
    }

    /** Submit only the server-generated fields and classify the response without retaining its contents. */
    @Override
    public Receipt send(Message message) {
        if (!enabled()) return new Receipt(Status.REJECTED); // Repeat the guard at the network boundary.
        try {
            return client.post().uri("https://api.resend.com/emails") // No user-supplied URL or redirect.
                    .headers(headers -> headers.setBearerAuth(key)) // Authentication stays in the request header.
                    .header(HttpHeaders.USER_AGENT, "account-notifications/1.0") // Identify this application role.
                    .header("Idempotency-Key", message.requestId().toString()) // One identifier per reservation.
                    .contentType(MediaType.APPLICATION_JSON) // Spring serializes the map safely.
                    .body(Map.of("from", message.from(), "to", List.of(message.to()), // A single recipient.
                            "subject", message.subject(), "text", message.text(), "html", message.html()))
                    .exchange((request, response) -> { // Inspect statuses directly without logging error bodies.
                        var code = response.getStatusCode(); // Preserve the difference between refusal and uncertainty.
                        if (code.value() == 429) { // Too many requests. Hold future reservations until the deadline.
                            return new Receipt(Status.THROTTLED, pause(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)));
                        }
                        if (code.is4xxClientError()) return new Receipt(Status.REJECTED); // Definite refusal.
                        if (!code.is2xxSuccessful()) return new Receipt(Status.UNKNOWN); // No trustworthy acceptance.
                        byte[] body = response.getBody().readNBytes(8193); // One extra byte detects oversize replies.
                        if (body.length > 8192) return new Receipt(Status.UNKNOWN); // Bound JSON parsing work.
                        String id = json.readTree(body).path("id").asString(""); // Missing or non-text ID fails closed.
                        if (!UUID.fromString(id).toString().equalsIgnoreCase(id)) return new Receipt(Status.UNKNOWN);
                        return new Receipt(Status.ACCEPTED); // This proves submission only.
                    });
        } catch (RuntimeException failure) { // Includes malformed JSON, invalid IDs and Spring network failures.
            return new Receipt(Status.UNKNOWN); // Exception details could contain private message data.
        }
    }

    private static int pause(String header) {
        try {
            return Math.clamp(Long.parseLong(header), 1, 31 * 86400); // Minimum one second, maximum 31 days.
        } catch (NumberFormatException invalid) { // Missing or unusable instructions get a conservative default.
            return 60; // Wait one minute before considering any new attempt.
        }
    }
}
