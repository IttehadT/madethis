package org.madethis.platform.config;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

/** Fast configuration checks need neither a servlet container nor a database. */
class InstallationTest {
    @Test
    void productionAndTestDomainsCannotBeConfused() {
        PublicIdentity.validateDomain("example.org", false);
        for (String invalid : new String[]{"example.org", "bad-.test", "https://site.test", "*.test", "x..test"}) {
            assertThatThrownBy(() -> PublicIdentity.validateDomain(invalid, true))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> PublicIdentity.validateDomain("profiles.test", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyAReviewedLocalFilenameIsAllowed(@TempDir Path directory) throws IOException {
        var env = new MockEnvironment().withProperty("BRANDING_DIR", directory.toString());
        var installation = new Installation();
        for (String invalid : new String[]{"../icon.png", "https://e.test/icon.svg", "missing.svg", "icon.js"}) {
            env.setProperty("BRAND_LOGO", invalid);
            assertThatThrownBy(() -> installation.logo(env)).isInstanceOf(IllegalArgumentException.class);
        }
        Files.writeString(directory.resolve("symbol.svg"), "<svg xmlns='http://www.w3.org/2000/svg'/>");
        env.setProperty("BRAND_LOGO", "symbol.svg");
        assertThat(installation.logo(env).contentType()).isEqualTo("image/svg+xml");
    }

    @Test
    void rejectsUnknownAppearanceModes() {
        assertThatThrownBy(() -> new PublicIdentity("profiles.test", "Example", null, "invalid", "auto",
                "Maintainer", "https://example.org", "https://example.org/source"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
