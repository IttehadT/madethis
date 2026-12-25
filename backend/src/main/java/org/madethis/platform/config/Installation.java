/*
 * Start here to see how Java turns installation settings into browser data.
 * The launcher reads config/project.env and passes values through the process environment.
 * Spring calls the two methods marked @Bean when the backend starts.
 * First it prepares an optional logo, then it supplies that Logo to identity(...).
 * The resulting PublicIdentity contains only the fields the browser may see.
 * ConfigController later uses those objects for the two public GET requests.
 * A bad setting stops startup before a visitor can receive a broken link.
 * In this file braces group code, parentheses hold arguments and a semicolon ends a statement.
 */
package org.madethis.platform.config; // package gives these classes a shared namespace. It follows the folder structure.

import java.io.IOException; // import lets us use the short name for a file-reading failure.
import java.nio.file.Files; // Static file operations such as opening a stream.
import java.nio.file.Path; // Represents a filesystem location with platform-specific separators.

import org.springframework.context.annotation.Bean; // @Bean registers a method's result in Spring's object registry.
import org.springframework.context.annotation.Configuration; // Marks a class whose methods prepare shared objects.
import org.springframework.core.env.Environment; // Reads settings by key without hardcoding their values here.

/** Converts the launcher's validated public settings to the two resources the browser may read. */
@Configuration(proxyBeanMethods = false) // No method calls another bean method, so Spring can skip its extra proxy class.
class Installation { // class groups the factories. Without public, this name is visible inside this package.
    // static shares one value. final prevents a later assignment. String means text.
    static final String LOGO_PATH = "/api/v1/brand-logo";

    /** Spring calls this factory once. Service credentials are never copied into the API record. */
    @Bean // Spring supplies both arguments by their Java types.
    PublicIdentity identity(Environment settings, Logo logo) { // Return type, method name, then two typed parameters.
        // Read the mode once so every later request uses the same validated domain.
        // Declare a String named domain. The call fails for a missing key.
        String domain = settings.getRequiredProperty("BASE_DOMAIN");
        // A switch expression chooses one boolean value from a mode name.
        boolean local = switch (settings.getRequiredProperty("APP_ENV")) {
            case "local" -> true; // The arrow gives the result of the matching case.
            case "production" -> false; // Production requires the actual DNS suffix.
            default -> throw new IllegalArgumentException("Invalid APP_ENV"); // throw stops the method for unknown modes.
        }; // This semicolon completes the assignment that began with boolean local.
        PublicIdentity.validateDomain(domain, local); // A static method is called on a class. It throws if the domain is unsafe.

        // Restrict both path segments before building the only supported source links.
        String handle = settings.getRequiredProperty("AUTHOR_HANDLE"); // Keep a handle like octo separate from its full URL.
        String repo = settings.getRequiredProperty("REPOSITORY_NAME"); // Only one repository path segment belongs here.
        // ! means false for a valid match. The pattern permits a 1–39 character handle.
        if (!handle.matches("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?")
                // || means either failure rejects the pair. A slash cannot enter the path.
                || !repo.matches("[A-Za-z0-9_-][A-Za-z0-9._-]{0,99}")) {
            // Report the field group without printing untrusted values.
            throw new IllegalArgumentException("Invalid repository attribution");
        }
        String author = "https://github.com/" + handle; // + joins strings into one profile address.
        // Example with BRAND_LOGO blank: the returned logoUrl is null and Angular draws the brand as text.
        // new constructs a record. Read the next lines as more arguments in field order.
        return new PublicIdentity(domain, settings.getRequiredProperty("BRAND_NAME"),
                // == compares. If empty, ? picks null, otherwise : picks the public path.
                logo.bytes().length == 0 ? null : LOGO_PATH,
                // Read color and transparency independently.
                settings.getRequiredProperty("COLOR_MODE"), settings.getRequiredProperty("GLASS_MODE"),
                // The last argument extends the profile link with the repository name.
                settings.getRequiredProperty("AUTHOR_NAME"), author, author + "/" + repo);
    }

    /** The file path stays server-side. The endpoint accepts no path or filename from a visitor. */
    record Logo(String contentType, byte[] bytes) {} // A record generates a constructor and accessors. byte[] is an array of bytes.

    /**
     * Only operator-reviewed assets live in this folder. Read once, with a size limit,
     * so later file changes cannot silently change the content served to users.
     */
    @Bean // This factory runs before identity can receive its Logo argument.
    Logo logo(Environment settings) throws IOException { // throws declares a possible file error to the caller.
        // A blank value is allowed. A missing setting indicates a broken setup.
        String name = settings.getRequiredProperty("BRAND_LOGO");
        if (name.isEmpty()) { // This branch keeps the page working while the owner prepares artwork.
            return new Logo("application/octet-stream", new byte[0]); // A zero-length array represents the text-only option.
        }
        // The doubled backslash passes one escape to the pattern, making the dot literal.
        if (!name.matches("[A-Za-z0-9_-]{1,80}\\.(svg|png)")) {
            // Reject directory separators and unexpected extensions.
            throw new IllegalArgumentException("Invalid BRAND_LOGO filename");
        }
        // First limit which file can be opened, then bound the number of bytes read.
        // Use the default folder if no directory is supplied. Resolve the actual path.
        Path directory = Path.of(settings.getProperty("BRANDING_DIR", "config/branding")).toRealPath();
        Path file = directory.resolve(name); // Join the trusted directory to the checked filename.
        // Reject symbolic links even if their target would be a file.
        if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            // Fail at startup instead of returning a broken image later.
            throw new IllegalArgumentException("Missing or unsafe branding file");
        }
        // try with resources closes the stream on return or error. var infers its type.
        try (var stream = Files.newInputStream(file)) {
            int limit = 1024 * 1024; // An int stores a whole number. Multiplying gives one mebibyte.
            byte[] bytes = stream.readNBytes(limit + 1); // One extra byte distinguishes an exact fit from a larger file.
            if (bytes.length == 0 || bytes.length > limit) { // An array has a length field. Either invalid size enters this branch.
                // An invalid file prevents this bean from being created.
                throw new IllegalArgumentException("Branding image must be between 1 byte and 1 MiB");
            }
            // The suffix selects a media type. Only reviewed artwork belongs here.
            return new Logo(name.endsWith(".svg") ? "image/svg+xml" : "image/png", bytes);
        }
    }
}
