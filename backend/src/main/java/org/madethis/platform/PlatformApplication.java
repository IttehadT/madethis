/*
 * This is the Java program's entry point. The JVM starts at main below.
 * The JVM is the program that runs compiled Java classes.
 * Spring Boot handles the web server, database connections and dependency wiring.
 * It discovers application classes below the package declared here.
 * Flyway runs automatically in development. A release runs --migrate separately.
 * That short process owns schema changes and never starts HTTP or scheduled work.
 * HTTP requests then pass through HttpSecurityConfiguration.
 * There is no hardcoded test login or default password.
 */
package org.madethis.platform; // A package groups related Java classes under a unique name.

import org.flywaydb.core.Flyway; // Use the same migration library and SQL inside the packaged JAR.
import org.springframework.boot.SpringApplication; // Imports the helper that starts Spring.
import org.springframework.boot.autoconfigure.SpringBootApplication; // Imports the annotation that turns on automatic setup.
// Identifies the fallback account feature to exclude.
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Spring scans this package and its children for controllers and configuration.
 * update: Account sessions handle login. Spring must never create or print a fallback password.
 */
// An annotation supplies instructions to Spring. .class means the type itself.
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class PlatformApplication { // public lets the JVM access this class outside its package. The braces hold its members.
    // update: DNS and mail share Spring's timers. Disabling DNS alone must leave mail cleanup running.
    // A static nested class can be constructed without an instance of PlatformApplication.
    @org.springframework.context.annotation.Configuration(proxyBeanMethods=false)
    @org.springframework.scheduling.annotation.EnableScheduling
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name="PLATFORM_SCHEDULE",havingValue="true",matchIfMissing=true)
    static class BackgroundWork {} // The integration tests call the same jobs directly instead of waiting.

    // static means no object is needed. void returns no value. String[] holds command arguments.
    public static void main(String[] args) {
        // update: An exact match prevents a misspelled extra flag from starting the web server as the owner.
        if (args.length != 0 && "--migrate".equals(args[0])) {
            if (args.length != 1) throw new IllegalArgumentException("Expected --migrate alone");
            // configure() starts a builder. Each dot below adds one choice to the same migration plan.
            Flyway.configure()
                    .dataSource(required("DB_URL"), required("DB_USER"), required("DB_PASSWORD")) // Owner only.
                    .cleanDisabled(true) // Never let this process wipe an existing database.
                    .validateOnMigrate(true) // Earlier SQL must still match Flyway's recorded checksums.
                    .load().migrate(); // Lock the history table and run only pending versions. Failure exits nonzero.
            return; // Do not let the privileged connection settings reach the HTTP application.
        }
        // Call run on the SpringApplication class with our starting type and arguments.
        SpringApplication.run(PlatformApplication.class, args);
    }

    /** Reject missing migration credentials without copying any private values into errors. */
    private static String required(String key) {
        String value = System.getenv(key); // Look up the variable by its name in this short-lived process.
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing " + key);
        return value; // Return a nonblank String to the builder above.
    }
}
