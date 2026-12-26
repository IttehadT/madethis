# Publishing an approved CV

[Commands and lab setup](BUILD.md#16-publishing) · [Specification](PROJECT.md#54-pdf-and-hosted-personal-page)

## 4.1 Review visible fields

[PublicCv](../backend/src/main/java/org/madethis/platform/cv/PublicCv.java) constructs a new record from checked fields. A name and project can appear together without copying the owner's email. An unchecked field contributes no value. A missing indexing choice defaults to false.

The [sharing panel](../frontend/src/app/features/cv/sharing.ts) uses the normal private save. The preview compares the server revision with the displayed draft. Another edit removes the preview and cancels consent. A checked box alone never publishes.

**Review.** Why project on the server? A modified browser cannot bypass it. Can a blank row qualify? No. Does indexing grant access? No, publication is a separate decision.

**Evidence** — 12 backend tests, Angular lint, build and the private preview browser lab passed.
