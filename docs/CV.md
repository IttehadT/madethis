# Private CV editor

See [build instructions](BUILD.md#15-cv-editor) and the [product contract](PROJECT.md#5-cv-data-form-and-public-rendering). Everything in this phase is private.

## 3.1 Store a private draft

[CvDocument](../backend/src/main/java/org/madethis/platform/cv/CvDocument.java) is a Java record. Its components define the fields and generate accessors. For example `cv.projects().getFirst().name()` reads the name on the first project. A compact constructor checks field limits and supplies empty lists before a record exists. [CvCodec](../backend/src/main/java/org/madethis/platform/cv/CvCodec.java) checks the JSON types and byte budget. A missing optional section is fine. An unknown key is rejected.

[Migration V22](../backend/src/main/resources/db/migration/V22__cv_drafts.sql) adds a unique owner reference, JSONB document and revision. JSONB lets the database store the structured document together. Version 1 identifies the shape of the data. Revision 1 identifies a particular save. Defaults are private, and the database also caps its normalized text at 250 KiB. [Angular types](../frontend/src/app/features/cv/document.ts) use the same section names. See [the draft example](PROJECT.md#91-examples-for-the-first-integration-tests).

**Review.** What changes after an edit? The revision. What protects ownership uniqueness? A database constraint. Why count bytes? One displayed character can require several bytes.

**Evidence** — Six PostgreSQL and foundation tests passed, including an incomplete project round trip and invalid input cases. Angular lint passed.

## 3.2 Protect saves across clients

The [controller](../backend/src/main/java/org/madethis/platform/cv/CvController.java) passes the session owner's ID into [CvService](../backend/src/main/java/org/madethis/platform/cv/CvService.java). A GET returns an empty revision zero until the first successful PUT. [CvStore](../backend/src/main/java/org/madethis/platform/cv/CvStore.java) locks the account row, which exists even before a first draft. PostgreSQL checks the revision again in the write itself.

Imagine two writers loading revision 4. One commits revision 5. The other receives HTTP 409 with `VERSION_CONFLICT` and `latestRevision: 5`. It must review the new version. A rolling minute permits thirty saves even across restarts. The [MCP tools](MCP.md) use this same service. V23 marks older OAuth connections as ineligible for private drafts until reconnection. A write grant alone returns a new revision only.

**Review.** Who supplies the owner? Spring Security. What prevents two first saves? Account locking and a unique index. Does saving require a website? No.

**Evidence** — Four browser API tests passed first. Then 23 backend tests including MCP consent, revisions and database limits passed. Angular lint and production build passed. GitHub's earlier main run 51912519762 succeeded.

## 3.3 Edit and preview

Open [the editor](http://127.0.0.1:4200/account/cv) after signing in. In [Editor](../frontend/src/app/features/cv/editor.ts) a form control emits a new value. The document signal tells [CvSheet](../frontend/src/app/features/cv/sheet.ts) to refresh immediately. The form and preview share one in-memory value. Changing the mobile view does not create another draft. The template interpolates text safely.

**Review.** Where does a keystroke go first? Into the form. Can a draft exist without a website? Yes. Does changing views trigger a save? No.

**Evidence** — Angular lint, production build and Edge passed. The browser verified private saving, reload, inline validation, offline preview and a 390 px mobile view.

## 3.4 Organize repeated sections

[Entries](../frontend/src/app/features/cv/entries.ts) gives each collection a typed FormArray. Moving a project removes its existing form group silently, then inserts it once at the chosen index. A single change reaches the preview. Each role has its own ordered array of up to ten bullet points. Inline checks guard HTTPS links and dates. The [preview template](../frontend/src/app/features/cv/sheet.html) uses text interpolation for all user content.

**Review.** What follows an entry when moved? Its controls and values. Why hide an invalid link? The preview works before server validation. How many entries fit in one major section? Twenty-five.

**Evidence** — Angular lint and build passed. Edge checked reversed dates, rejected links, keyboard moves of bullets, entries and sections, deletion and persistence.

## 3.5 Save without losing edits

In [Editor](../frontend/src/app/features/cv/editor.ts), a new edit replaces the previous 800 ms timer. One in-flight request owns an immutable document. When its reply arrives, only that exact object can clear the unsaved flag. A newer object uses the newly returned revision for the next write. Repeated automatic saves are spaced by at least 2.05 seconds. PostgreSQL enforces the shared limit across clients.

A network failure leaves the text on screen. Two bounded retries and a manual retry use the normal revision check. The browser warns before leaving with unsaved changes. No private draft goes into local storage.

**Review.** Why cancel the previous timer? To combine keystrokes. What if a response is lost after commit? Recheck the revision. Why warn before closing? The latest changes may still be in memory.

**Evidence** — Lint, build and Edge passed. A delayed response left a second edit intact. The next save used revision +1. Offline editing, a close warning and recovery by retry passed.

## 3.6 Compare two revisions

[Compare](../frontend/src/app/features/cv/compare.ts) keeps three versions in memory. The baseline is the last acknowledged save. The local copy contains the owner's pending edits. The latest GET supplies the other writer's work. A changed phone and changed name can coexist. Changing the same headline requires a choice. Each ordered list is compared as a unit because positions move when entries are deleted or reordered.

Reload explicitly discards the edits in this tab. Applying a merge uses the latest revision and can still get another conflict. No hidden force-save bypasses the check.

**Review.** When do writes pause? On HTTP 409. What if the new GET fails? Local data stays in memory for retry. Why compare three versions? To identify independent edits.

**Evidence** — 19 backend tests passed, including a stale browser write after MCP. Angular lint, build and a two-tab Edge exercise verified review, explicit merge, retained independent changes and discard.

## 3.7 Protect private photos

Start with [PhotoImage](../backend/src/main/java/org/madethis/platform/cv/PhotoImage.java). The [Java image reader](https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/javax/imageio/ImageReader.html) checks the dimensions before allocating pixels. A [WebP reader](https://central.sonatype.com/artifact/com.twelvemonkeys.imageio/imageio-webp) extends the available codecs. Repainting onto a fresh canvas and writing JPEG drops metadata. Compare the signature and size checks with [OWASP file upload guidance](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html).

In [PhotoStore](../backend/src/main/java/org/madethis/platform/cv/PhotoStore.java), `UUID` is a generated file key. Knowing the key grants no access. A query checks the current account before each read. An upload is staged until a revision-checked save references it. Old references disappear with that same transaction. A trigger adds the key to a durable removal queue. The [restore exercise](../infra/scripts/rehearse-recovery.sh) verifies an older backup against a newer list of surviving assets.

**Review.** Why check pixels and bytes? A tiny file may expand dramatically. Why check the revision before removing an old file? Another tab may still own the winning edit. Why queue cleanup? The database and filesystem cannot commit together.

**Evidence** — 17 backend tests passed, including quota, owner, export and removal cases. Lint, Angular build and the WebP browser lab passed. Three encrypted restores, missing-file rejection and the closed release rehearsal passed.

## 3.8 Switch CV themes

The [theme list](../frontend/src/app/features/cv/document.ts) uses `as const`. That tells TypeScript to keep four exact strings as valid choices. The [picker](../frontend/src/app/features/cv/editor.html) passes a choice into `layout`, which makes a copy of the settings with just that value changed. Autosave applies the same revision checks as editing a name.

The [sheet](../frontend/src/app/features/cv/sheet.ts) sets its own data attribute. [Paper tokens](../frontend/src/styles/theme.scss) select ink, type and spacing independently of the site's light or dark preference. In Java, [CvDocument](../backend/src/main/java/org/madethis/platform/cv/CvDocument.java) validates IDs against the list that [McpTools](../backend/src/main/java/org/madethis/platform/mcp/McpTools.java) returns. The tool requires read permission and never loads a person's CV.

**Review.** Why copy settings? An older request must keep its original values. Why attach a theme to each sheet? Two revisions can use different designs. Why test rendered colors? The browser applies inherited values before displaying text.

**Evidence** — 22 backend tests, format, lint, build, the Edge CV lab and the authenticated Inspector lab passed. All four themes retained text, passed the 4.5 contrast check on the tested sample and fit desktop and phone previews.

## 3.9 Print a private CV

Select **Print / PDF** from the preview. Choose **Save as PDF** and leave browser headers and footers off. The file includes what you entered in the private preview, including contact details. Printing works before an autosave finishes. Check the save indicator separately before closing. No public handle or provider account is needed.

The [button handler](../frontend/src/app/features/cv/editor.ts) waits for the portrait to decode. If the editor changes during that wait, it asks you to review the current version. The browser prints the same [semantic HTML](../frontend/src/app/features/cv/sheet.html) that you see on screen. The [page rules](../frontend/src/styles.scss) choose physical paper and remove the controls. The [sheet styles](../frontend/src/app/features/cv/sheet.scss) keep headings with their entries and allow long words to wrap. The screen preview scrolls continuously. The print dialog shows the actual breaks.

In the [Edge exercise](../frontend/e2e/cv.lab.ts), the first test document once produced a blank second page. A minimum height meant to fill the screen also filled the entire paper height before margins. Resetting it in print fixed the extra page. Use the independent text check in the [build guide](BUILD.md#checkpoint-39) to catch lost text, unwanted UI and split entries. The sample PDFs and browser screenshots stay under ignored `.local/`.

**Review.** Why wait for the image? Its bytes may still be decoding. Why keep real headings and links? The browser can export selectable text and clickable links. Does printing publish the CV? No. The saved file stays with you.

The gateway logout check failed once immediately after the other browser suite and passed in a fresh request window. The two suites share a loopback peer with a 60-request session budget. The first check did not record the response status, so the precise cause remains unconfirmed. Space the runs as shown in the [logout follow-up](BUILD.md#checking-the-logout-response).

The [session test](../frontend/e2e/session.spec.ts) now checks the original POSTs in order. Without the proof, Spring returns 403. With the proof, Spring sends 303 and the browser follows the link home. Looking only at the final page hides this distinction. After 57 controlled local reads, the test's two proof reads and the rejected POST consumed requests 58–60. The protected POST then returned 429 and a 53-second wait. This reproduces the symptom while keeping the [session budget](../backend/src/main/java/org/madethis/platform/config/BrowserSessionFilter.java) unchanged.

**Environment.** The native Docker CLI was absent. The standalone Compose binary validated both models. Test Linux container execution and actual device printing separately.

**Evidence** — 139 Spring tests, 7 Node tests, 3 Angular tests, format, lint, build, 6 native Edge checks, the CV exercise and 3 gateway checks passed. Three native-only cases skipped at the gateway. All five PDFs passed text, portrait, link, ink, page and margin checks.
