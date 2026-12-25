/*
 * This is the Java program's entry point. The JVM starts at main below.
 * The JVM is the program that runs compiled Java classes.
 * Spring Boot handles the web server, database connections and dependency wiring.
 * It discovers application classes below the package declared here.
 * Flyway runs pending SQL migrations before startup finishes.
 * HTTP requests then pass through HttpSecurityConfiguration.
 * There is no hardcoded test login or default password.
 */
package org.madethis.platform; // A package groups related Java classes under a unique name.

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
        // Call run on the SpringApplication class with our starting type and arguments.
        SpringApplication.run(PlatformApplication.class, args);
    }
}
