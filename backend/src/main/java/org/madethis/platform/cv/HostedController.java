/*
 * A single-label wildcard host is validated before Spring reaches this controller.
 * Only the server filter can create the hostedHandle attribute.
 * Public reads have no account, session or caller-supplied owner argument.
 * Nginx exposes only the portrait path. The renderer uses the internal path.
 * A missing handle returns 404. An unpublished name returns an empty state.
 * The deployment never caches one person's page under another person's host.
 * The private photo identifier never appears in an anonymous URL.
 */
package org.madethis.platform.cv;

import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class HostedController {
    private final PublicationService service;
    HostedController(PublicationService service) { this.service=service; }

    @GetMapping("/internal/public-cv")
    ResponseEntity<PublicationService.Page> read(@RequestAttribute("hostedHandle") String handle) {
        var page=service.page(handle);
        if(page==null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().header("Cache-Control","no-store").body(page);
    }

    @GetMapping(value="/api/v1/public/assets/{id}",produces="image/jpeg")
    ResponseEntity<byte[]> image(@RequestAttribute("hostedHandle") String handle,@PathVariable UUID id) {
        try {
            byte[] data=service.portrait(handle,id);
            if(data==null) return ResponseEntity.notFound().build();
            return ResponseEntity.ok().header("Cache-Control","no-store")
                    .header("Cross-Origin-Resource-Policy","same-origin").body(data);
        } catch(CvService.Problem unavailable) {
            // A revoked asset stays unavailable even if it disappears during this read.
            return ResponseEntity.status("PHOTO_STORAGE".equals(unavailable.getMessage()) ? 503 : 404).build();
        }
    }
}
