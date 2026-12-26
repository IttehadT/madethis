/*
 * Build the only document allowed to cross from the editor to a visitor.
 * A missing checkbox always means private, including when a field is added later.
 * Rebuild the personal record explicitly so login data can never be inferred.
 * Whole sections are opt-in. Empty rows cannot satisfy the publication rule.
 * Keep the private photo key separately. A public document never contains it.
 * Preview and publication run this same projection on a saved revision.
 * No method here writes a row or makes a private draft public.
 */
package org.madethis.platform.cv;

import java.util.List;
import java.util.UUID;

record PublicCv(CvDocument document, UUID photo, boolean ready) {
    /** Reduce the draft to the user's selected fields before serialization. */
    static PublicCv select(CvDocument source) {
        var settings = source.settings();
        var fields = settings.publicFields(); // An empty list is a fully private CV.
        var p = source.personal();
        var person = new CvDocument.Personal(
                fields.contains("personal.fullName") ? p.fullName() : "",
                fields.contains("personal.headline") ? p.headline() : "",
                fields.contains("personal.summary") ? p.summary() : "",
                fields.contains("personal.location") ? p.location() : "",
                fields.contains("personal.email") ? p.email() : "",
                fields.contains("personal.phone") ? p.phone() : "",
                fields.contains("personal.links") ? p.links().stream().filter(l -> !l.url().isBlank()).toList() : List.of(),
                null); // The browser gets a separate scoped URL for an approved image.

        var doc = new CvDocument(1,person,
                fields.contains("education") ? source.education() : List.of(),
                fields.contains("experience") ? source.experience() : List.of(),
                fields.contains("projects") ? source.projects() : List.of(),
                fields.contains("skills") ? source.skills() : List.of(),
                fields.contains("additional") ? source.additional() : List.of(),
                new CvDocument.Settings(settings.theme(),settings.pageSize(),settings.order(),List.of(),settings.indexable()));
        // A blank row, a date alone or a contact address cannot stand in for a meaningful introduction.
        boolean content = !person.summary().isBlank()
                || doc.education().stream().anyMatch(x -> text(x.institution(),x.degree(),x.details()))
                || doc.experience().stream().anyMatch(x -> text(x.employer(),x.title(),x.description())
                    || x.bullets().stream().anyMatch(s -> !s.isBlank()))
                || doc.projects().stream().anyMatch(x -> text(x.name(),x.role(),x.description(),x.url(),x.source(),x.technologies()))
                || doc.skills().stream().anyMatch(x -> text(x.category(),x.items()))
                || doc.additional().stream().anyMatch(x -> text(x.title(),x.organization(),x.details(),x.url()));
        return new PublicCv(doc,fields.contains("personal.photoId") ? p.photoId() : null,
                !person.fullName().isBlank() && content);
    }

    private static boolean text(String... values) {
        for (String value : values) if (!value.isBlank()) return true;
        return false;
    }
}
