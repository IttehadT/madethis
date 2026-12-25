/*
 * Translate the handles HTTP contract into calls to ClaimService.
 * Spring Security checks the application host before this controller runs.
 * The public search receives one query parameter, never an owner.
 * A repeated parameter is ambiguous and gets a bad-request response.
 * Returning a record lets Spring serialize only the declared fields.
 * No session is required to search and no name is reserved by a GET.
 * The browser guard limits requests before they reach the database.
 */
package org.madethis.platform.claim; // Keep HTTP handling close to the service.

import jakarta.servlet.http.HttpServletRequest; // Inspect repeated query parameters without splitting commas.
import org.springframework.http.HttpStatus; // Standard response codes.
import org.springframework.web.bind.annotation.GetMapping; // Route read requests.
import org.springframework.web.bind.annotation.RestController; // Convert return values to JSON.
import org.springframework.web.server.ResponseStatusException; // Stop malformed requests safely.

@RestController // Register these methods with Spring MVC.
class ClaimController {
    private final ClaimService claims; // The service owns validation and lookup.

    ClaimController(ClaimService claims) {
        this.claims = claims; // Spring supplies the existing service object.
    }

    @GetMapping("/api/v1/handles/availability") // Public, rate-limited and read-only.
    ClaimService.Availability search(HttpServletRequest request) {
        String[] inputs = request.getParameterValues("handle"); // Missing yields null, duplicates yield several strings.
        if (inputs == null || inputs.length != 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return claims.search(inputs[0]); // Java arrays start at index zero.
    }
}
