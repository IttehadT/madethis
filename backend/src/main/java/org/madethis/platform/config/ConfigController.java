package org.madethis.platform.config;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Anonymous, read-only HTTP contract. Spring injects only the approved public resources. */
@RestController
class ConfigController {
    private final PublicIdentity identity;
    private final Installation.Logo logo;

    ConfigController(PublicIdentity identity, Installation.Logo logo) {
        this.identity = identity;
        this.logo = logo;
    }

    @GetMapping("/api/v1/config")
    PublicIdentity configuration() {
        return identity;
    }

    /** Serve SVG in a sandbox even if a visitor navigates directly to the image URL. */
    @GetMapping(Installation.LOGO_PATH)
    ResponseEntity<byte[]> logo() {
        if (logo.bytes().length == 0) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .header("Content-Type", logo.contentType())
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(logo.bytes());
    }
}
