# Private CV editor

See [build instructions](BUILD.md#15-cv-editor) and the [product contract](PROJECT.md#5-cv-data-form-and-public-rendering). Everything in this phase is private.

## 3.1 Store a private draft

[CvDocument](../backend/src/main/java/org/madethis/platform/cv/CvDocument.java) is a Java record. Its components define the fields and generate accessors. For example `cv.projects().getFirst().name()` reads the name on the first project. A compact constructor checks field limits and supplies empty lists before a record exists. [CvCodec](../backend/src/main/java/org/madethis/platform/cv/CvCodec.java) checks the JSON types and byte budget. A missing optional section is fine. An unknown key is rejected.

[Migration V22](../backend/src/main/resources/db/migration/V22__cv_drafts.sql) adds a unique owner reference, JSONB document and revision. JSONB lets the database store the structured document together. Version 1 identifies the shape of the data. Revision 1 identifies a particular save. Defaults are private, and the database also caps its normalized text at 250 KiB. [Angular types](../frontend/src/app/features/cv/document.ts) use the same section names. See [the draft example](PROJECT.md#91-examples-for-the-first-integration-tests).

**Review.** What changes after an edit? The revision. What protects ownership uniqueness? A database constraint. Why count bytes? One displayed character can require several bytes.

**Evidence** — Six PostgreSQL and foundation tests passed, including an incomplete project round trip and invalid input cases. Angular lint passed.
