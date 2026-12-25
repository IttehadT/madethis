/*
 * These unit tests isolate the two mail transports from PostgreSQL and signup.
 * Spring's mock server intercepts requests before they can open a network socket.
 * We can inspect the real JSON and headers using a synthetic key and fake addresses.
 * A malformed success, rate limit or timeout must never count as confirmed acceptance.
 * An extra unexpected request would fail the test, which catches accidental retries.
 * A controllable clock lets the local inbox age half an hour in a single test.
 * The same tests run without an external account, credentials or network allowance.
 */
package org.madethis.platform.auth; // Test the internal contract without adding a public send endpoint.

import static org.assertj.core.api.Assertions.assertThat; // Check the sender's decisions.
import static org.mockito.Mockito.mock; // Supply a controlled clock.
import static org.mockito.Mockito.when; // Set the instant returned by that clock.
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*; // Inspect the outgoing request.
import static org.springframework.test.web.client.response.MockRestResponseCreators.*; // Build responses and failures.

import java.net.SocketTimeoutException; // Simulate a dropped provider reply.
import java.time.Clock; // Allows the test to advance time.
import java.time.Instant; // A fixed starting instant for the expiry check.
import java.util.UUID; // Synthetic request and provider identifiers.

import org.junit.jupiter.api.Test; // Each test gets a fresh mock server.
import org.junit.jupiter.api.extension.ExtendWith; // Install console capture.
import org.madethis.platform.auth.AccountMailSender.Message; // Same message type as the service uses.
import org.madethis.platform.auth.AccountMailSender.Receipt; // Compare the result and cooldown together.
import org.madethis.platform.auth.AccountMailSender.Status; // Only safe status names cross the transport boundary.
import org.springframework.boot.test.system.CapturedOutput; // Inspect the failure path for leaks.
import org.springframework.boot.test.system.OutputCaptureExtension; // Temporarily collect console messages.
import org.springframework.http.HttpMethod; // Assert that submission uses POST.
import org.springframework.http.HttpStatus; // Named HTTP response codes.
import org.springframework.http.MediaType; // Tell the client that the reply contains JSON.
import org.springframework.mock.env.MockEnvironment; // Never read a real credential during testing.
import org.springframework.test.web.client.MockRestServiceServer; // Intercept requests from this specific builder.
import org.springframework.web.client.RestClient; // Use exactly the same client API as the live adapter.
import tools.jackson.databind.ObjectMapper; // Parse the simulated reply.

@ExtendWith(OutputCaptureExtension.class) // The failure test requests the captured console output.
class AccountMailSenderTest {
    private final RestClient.Builder builder = RestClient.builder(); // Create the builder first.
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build(); // Attach before build().
    private final MockEnvironment settings = new MockEnvironment().withProperty("APP_ENV", "production")
            .withProperty("ACCOUNT_MAIL_ENABLED", "true").withProperty("RESEND_API_KEY", "fixture-only"); // Synthetic inputs.
    private final Message message = new Message(UUID.randomUUID(), "accounts@notify.profiles.test",
            "reader@example.test", "Verify your email", "private-plain-text", "<p>private-html</p>"); // No real link.

    private ResendAccountMailSender sender() {
        return new ResendAccountMailSender(settings, new ObjectMapper(), builder.build()); // Bound to our mock.
    }

    @Test
    void requiresProductionAndBothExplicitSettings() {
        settings.setProperty("APP_ENV", "local"); // A leaked key cannot enable local network calls.
        assertThat(sender().enabled()).isFalse();
        settings.setProperty("APP_ENV", "production"); // Production still needs an explicit switch.
        settings.setProperty("ACCOUNT_MAIL_ENABLED", "false");
        assertThat(sender().enabled()).isFalse();
        settings.setProperty("ACCOUNT_MAIL_ENABLED", "true"); // A switch alone cannot enable sending.
        settings.setProperty("RESEND_API_KEY", " ");
        assertThat(sender().send(message).status()).isEqualTo(Status.REJECTED); // Even direct calls fail closed.
        server.verify(); // There were no HTTP calls.
    }

    @Test
    void oneSubmissionHasExactlyOneRecipientAndBothFormats() {
        server.expect(requestTo("https://api.resend.com/emails")) // Check the exact fixed destination.
                .andExpect(method(HttpMethod.POST)) // The key must travel only in a header.
                .andExpect(header("Authorization", "Bearer fixture-only"))
                .andExpect(header("Idempotency-Key", message.requestId().toString())) // Same ID as the reservation.
                .andExpect(content().json("""
                        {"from":"accounts@notify.profiles.test","to":["reader@example.test"],
                         "subject":"Verify your email","text":"private-plain-text","html":"<p>private-html</p>"}
                        """, org.springframework.test.json.JsonCompareMode.STRICT)) // No hidden CC or BCC fields.
                .andRespond(withSuccess("{\"id\":\"" + UUID.randomUUID() + "\"}", MediaType.APPLICATION_JSON));
        assertThat(sender().send(message)).isEqualTo(new Receipt(Status.ACCEPTED)); // Valid ID confirms submission.
        server.verify(); // All expectations were satisfied exactly once.
    }

    @Test
    void throttleUsesProviderDelayAndFallsBackWhenAbsent() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "85")); // Seconds.
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)); // No advice from the provider.
        assertThat(sender().send(message)).isEqualTo(new Receipt(Status.THROTTLED, 85)); // Honor the provider.
        assertThat(sender().send(message)).isEqualTo(new Receipt(Status.THROTTLED, 60)); // Apply the fallback.
        server.verify(); // Two explicit attempts, no automatic retries.
    }

    @Test
    void failuresAreBoundedAndDoNotLogProviderDetails(CapturedOutput output) {
        String url = "https://api.resend.com/emails"; // Match only the intended endpoint.
        server.expect(requestTo(url)).andRespond(withBadRequest().body("private-rejection")); // Definite refusal.
        server.expect(requestTo(url)).andRespond(withServerError()); // Acceptance is uncertain.
        server.expect(requestTo(url)).andRespond(withException(new SocketTimeoutException("private-timeout")));
        server.expect(requestTo(url)).andRespond(withSuccess("{\"id\":\"invalid\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess("x".repeat(8193), MediaType.APPLICATION_JSON)); // Too big.
        var adapter = sender(); // All five calls use a single mock transport.
        assertThat(adapter.send(message).status()).isEqualTo(Status.REJECTED); // First response is HTTP 400.
        for (int index = 0; index < 4; index++) { // Next four responses cannot prove acceptance.
            assertThat(adapter.send(message).status()).isEqualTo(Status.UNKNOWN);
        }
        server.verify(); // No unexpected retry or redirect was attempted.
        assertThat(output.getAll()).doesNotContain("private-rejection", "private-timeout", "fixture-only",
                message.to(), message.text(), message.html()); // Never leak credentials, recipient or message text.
    }

    @Test
    void localInboxDropsOldestPreviewAndEnforcesItsOwnViewingDeadline() {
        Clock clock = mock(Clock.class); // This fake only needs to answer instant().
        when(clock.instant()).thenReturn(Instant.EPOCH); // Start at a fixed instant.
        var inbox = new LocalMailCatcher(clock); // Test an isolated, initially empty inbox.
        inbox.send(message); // The first preview should be evicted by the twenty-first.
        for (int index = 0; index < 20; index++) {
            inbox.send(new Message(UUID.randomUUID(), message.from(), message.to(), "Later", "text", "html"));
        }
        assertThat(inbox.messages()).hasSize(20).doesNotContain(message); // Oldest was discarded.
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(1800)); // Simulate exactly thirty minutes.
        assertThat(inbox.messages()).isEmpty(); // Expired links stay out of the preview.
    }
}
