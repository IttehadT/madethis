package org.madethis.platform.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Converts the launcher's validated public settings to the two resources the browser may read. */
@Configuration(proxyBeanMethods = false)
class Installation {
    static final String LOGO_PATH = "/api/v1/brand-logo";

    /** Spring calls this factory once. Service credentials are never copied into the API record. */
    @Bean
    PublicIdentity identity(Environment settings, Logo logo) {
        String domain = settings.getRequiredProperty("BASE_DOMAIN");
        boolean local = switch (settings.getRequiredProperty("APP_ENV")) {
            case "local" -> true;
            case "production" -> false;
            default -> throw new IllegalArgumentException("Invalid APP_ENV");
        };
        PublicIdentity.validateDomain(domain, local);

        // Restrict both path segments before building the only supported source links.
        String handle = settings.getRequiredProperty("AUTHOR_HANDLE");
        String repo = settings.getRequiredProperty("REPOSITORY_NAME");
        if (!handle.matches("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?")
                || !repo.matches("[A-Za-z0-9_-][A-Za-z0-9._-]{0,99}")) {
            throw new IllegalArgumentException("Invalid repository attribution");
        }
        String author = "https://github.com/" + handle;
        return new PublicIdentity(domain, settings.getRequiredProperty("BRAND_NAME"),
                logo.bytes().length == 0 ? null : LOGO_PATH,
                settings.getRequiredProperty("COLOR_MODE"), settings.getRequiredProperty("GLASS_MODE"),
                settings.getRequiredProperty("AUTHOR_NAME"), author, author + "/" + repo);
    }

    /** The file path stays server-side. The endpoint accepts no path or filename from a visitor. */
    record Logo(String contentType, byte[] bytes) {}

    /**
     * Only operator-reviewed assets live in this folder. Read once, with a size limit,
     * so later file changes cannot silently change the content served to users.
     */
    @Bean
    Logo logo(Environment settings) throws IOException {
        String name = settings.getRequiredProperty("BRAND_LOGO");
        if (name.isEmpty()) {
            return new Logo("application/octet-stream", new byte[0]);
        }
        if (!name.matches("[A-Za-z0-9_-]{1,80}\\.(svg|png)")) {
            throw new IllegalArgumentException("Invalid BRAND_LOGO filename");
        }
        Path directory = Path.of(settings.getProperty("BRANDING_DIR", "config/branding")).toRealPath();
        Path file = directory.resolve(name);
        if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Missing or unsafe branding file");
        }
        try (var stream = Files.newInputStream(file)) {
            int limit = 1024 * 1024;
            byte[] bytes = stream.readNBytes(limit + 1);
            if (bytes.length == 0 || bytes.length > limit) {
                throw new IllegalArgumentException("Branding image must be between 1 byte and 1 MiB");
            }
            return new Logo(name.endsWith(".svg") ? "image/svg+xml" : "image/png", bytes);
        }
    }
}
