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

@Component
@ConditionalOnProperty(name="spring.ai.mcp.server.enabled",havingValue="true")
class McpSite {
    final boolean local;
    final String issuer,resource,host;
    final RSAKey key;
    static final Set<String> SCOPES=Set.of("profile:read","handle:claim","dns:request");

    McpSite(PublicIdentity identity,Environment env) throws Exception {
        local="local".equals(env.getRequiredProperty("APP_ENV"));
        if (!local && !"true".equals(env.getProperty("MCP_ENABLED")))
            throw new IllegalStateException("Production MCP is disabled");
        host=local ? "127.0.0.1:4200" : identity.baseDomain();
        issuer=(local ? "http://" : "https://")+host; // Never trust an incoming Host to construct a URL.
        resource=issuer+"/mcp";
        key=signingKey(env);
        if (!key.isPrivate() || key.size()<2048 || key.getKeyID()==null || key.getKeyID().isBlank())
            throw new IllegalStateException("Invalid OAuth signing key");
    }

    private RSAKey signingKey(Environment env) throws Exception {
        boolean test=local && env.getProperty("MCP_TEST_KEYS",Boolean.class,false);
        Path file=local ? Path.of(".local","mcp-signing.key") : Path.of(env.getRequiredProperty("OAUTH_ISSUER_KEY_FILE"));
        if (local && (test || !Files.exists(file))) {
            var generated=new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
            if (!test) {
                Files.createDirectories(file.getParent());
                Files.writeString(file,generated.toJSONString(),StandardOpenOption.CREATE_NEW); // Never overwrite a key.
            }
            return generated;
        }
        try { return RSAKey.parse(Files.readString(file)); }
        catch (Exception invalid) { throw new IllegalStateException("Cannot load OAuth key"); }
    }
}
