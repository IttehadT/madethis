/*
 * One installation has one trusted OAuth issuer and one resource URL.
 * Native development uses Angular's loopback proxy for both browser and client.
 * A live installation derives both URLs from its existing public domain.
 * Only an operator-supplied private key may sign production access tokens.
 * The local launcher keeps a separate generated key in the ignored workspace.
 * Integration tests generate a throwaway key without touching either file.
 * Nimbus owns key generation, JSON Web Key parsing and signature handling.
 */
package org.madethis.platform.mcp;

import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.nio.file.*;
import java.util.*;
import org.madethis.platform.config.PublicIdentity;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component // Spring constructs one installation object at startup.
@ConditionalOnProperty(name="spring.ai.mcp.server.enabled",havingValue="true") // Disabled installations need no OAuth files.
class McpSite {
    final boolean local;
    final String issuer,resource,host,clientId;
    final RSAKey key;
    static final Set<String> SCOPES=Set.of("profile:read","profile:write","handle:claim","dns:request","publish:request"); // Only implemented tools may request consent.

    McpSite(PublicIdentity identity,Environment env) throws Exception {
        local="local".equals(env.getRequiredProperty("APP_ENV")); // A missing environment fails startup.
        if (!local && !"true".equals(env.getProperty("MCP_ENABLED"))) // An accidental lab switch alone cannot enable production.
            throw new IllegalStateException("Production MCP is disabled");
        host=local ? "127.0.0.1:4200" : identity.baseDomain(); // The native test client must use the exact loopback port.
        issuer=(local ? "http://" : "https://")+host; // Never trust an incoming Host to construct a URL.
        resource=issuer+"/mcp"; // The only allowed audience is this exact endpoint.
        clientId=local ? "local-lab" : env.getRequiredProperty("MCP_CLIENT_ID"); // Public registration name.
        key=signingKey(env); // Load the persisted issuer identity before accepting requests.
        if (!key.isPrivate() || key.size()<2048 || key.getKeyID()==null || key.getKeyID().isBlank()) // Signing requires private material and a stable public key ID.
            throw new IllegalStateException("Invalid OAuth signing key");
    }

    private RSAKey signingKey(Environment env) throws Exception {
        boolean test=local && env.getProperty("MCP_TEST_KEYS",Boolean.class,false); // Tests use disposable in-memory keys.
        Path file=local ? Path.of(".local","mcp-signing.key") : Path.of(env.getRequiredProperty("OAUTH_ISSUER_KEY_FILE")); // Operators select the protected production path.
        if (local && (test || !Files.exists(file))) { // Only local mode may create a new key.
            var generated=new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate(); // Nimbus generates the key. A random ID labels it.
            if (!test) { // Only the persistent preview writes to disk.
                Files.createDirectories(file.getParent());
                Files.writeString(file,generated.toJSONString(),StandardOpenOption.CREATE_NEW); // Never overwrite a key.
            }
            return generated; // The decoder will use this key's public half.
        }
        try { return RSAKey.parse(Files.readString(file)); } // Reuse the existing key across restarts.
        catch (Exception invalid) { throw new IllegalStateException("Cannot load OAuth key"); } // A parser error could include private input.
    }
}
