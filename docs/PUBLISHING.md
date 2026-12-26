# Publishing an approved CV

[Commands and lab setup](BUILD.md#16-publishing) · [Specification](PROJECT.md#54-pdf-and-hosted-personal-page)

## 4.1 Review visible fields

[PublicCv](../backend/src/main/java/org/madethis/platform/cv/PublicCv.java) constructs a new record from checked fields. A name and project can appear together without copying the owner's email. An unchecked field contributes no value. A missing indexing choice defaults to false.

The [sharing panel](../frontend/src/app/features/cv/sharing.ts) uses the normal private save. The preview compares the server revision with the displayed draft. Another edit removes the preview and cancels consent. A checked box alone never publishes.

**Review.** Why project on the server? A modified browser cannot bypass it. Can a blank row qualify? No. Does indexing grant access? No, publication is a separate decision.

**Evidence** — 12 backend tests, Angular lint, build and the private preview browser lab passed.

## 4.2 Publish a saved revision

A [publication](../backend/src/main/java/org/madethis/platform/cv/PublicationService.java) checks the account lock, the website key, explicit confirmation and the revision. The key identifies the reviewed website state. The revision identifies the saved text. An older approval fails even when the owner unpublishes and later tries the same request.

[Migration 25](../backend/src/main/resources/db/migration/V25__publications.sql) keeps one current copy. A database trigger withdraws it in the same transaction as a switch away from hosted mode. The original draft stays editable. A CHECK constrains the stored size and a foreign key ties each photo to the same owner.

**Review.** What is a transaction? Changes that succeed or roll back together. Can a stale preview replace a newer draft? No. Does returning to hosted mode publish again? No.

**Evidence** — 37 backend tests and the browser publish and unpublish exercise passed. Angular lint and build passed.

## 4.3 Protect public reads

[HostedController](../backend/src/main/java/org/madethis/platform/cv/HostedController.java) receives the validated label as a server request attribute. The internal lookup returns only the selected document and an optional portrait URL. A visitor with the same photo URL on another host gets 404.

[PublicationStore](../backend/src/main/java/org/madethis/platform/cv/PublicationStore.java) joins the current handle, active account and public copy. The public image path uses the rotating publication ID. Changing the private draft keeps the old approved portrait available. Withdrawal disables the public link immediately.

**Review.** Why check the host twice? The gateway and application each protect their own boundary. What authorizes a photo? A matching active publication. Can a guest fetch the private API? No.

**Evidence** — 30 backend checks passed, including an isolated anonymous read, a cross-host denial and image withdrawal.

## 4.4 Render the approved website

[Node](../frontend/renderer/server.mjs) accepts a single validated label and sends one request to a fixed internal address. A hostname cannot change the upstream service. The [render function](../frontend/renderer/render.ts) uses Angular's [renderApplication](https://angular.dev/api/platform-server/renderApplication) with the validated canonical host and a fresh request context. It imports the same sheet component as the editor. No dashboard scripts or hydration data are shipped.

Inspect the raw response before trusting what the screen shows. The [browser test](../frontend/e2e/share.lab.ts) checks the title, canonical URL, noindex default, absence of private details, isolation and withdrawal. Keep the Java and Angular previews open. Start the renderer in its own root terminal after building. Run the gateway block in another PowerShell terminal. The last commands are the optional ARM64 archive rehearsal with the verified tools from 8.5.

**Review.** Why a fixed internal path? Prevent the client from choosing a server. Where is the canonical address built? From the configured domain and validated label. Is the draft in the source? No.

**Evidence** — Angular build and lint, the Nginx publishing exercise, closed rebrand and rollback rehearsal, and four ARM64 archive builds passed. Container execution remains unverified.

## 4.5 Review connected client requests

Open [PublicationService](../backend/src/main/java/org/madethis/platform/cv/PublicationService.java). A Java `record` gives each field a read method, so `choice.requestId()` reads the optional question the owner saw. A direct owner decision has no request ID. A client can ask a question with the new scope. It receives a reference, effect, deadline and editor link. It cannot submit a decision.

**Try it.** Ask to publish revision 3, then save revision 4 in another tab. The pending query no longer matches. The website key also changes after each publication or hosting change. A withdrawal uses that key and can proceed with an unfinished draft. Approval locks the owner, checks the live grant again and consumes the matching request in the same transaction. A rollback leaves the old public copy intact. Only the owner can export both the saved draft and the separate public copy.

**Review.** Why check the time in SQL as well as running a cleanup job? A request may expire between cleanups. Why does another connection with the same permissions fail to revive a request? The grant reference is specific to the original connection.

**Evidence** — 36 Spring tests, Angular lint and build passed. Inspector requested publication and withdrawal, the browser approved both, and disconnection denied further access. Tests covered rejection, CSRF, expiry, revocation, replay, export and erasure.

## 4.6 Report and recover public pages

**From visitor to moderator.** Open the report link on a hosted page. [The form](../frontend/src/app/features/account/safety.ts) pre-fills a valid name. The visitor can change it and must select a category and submit. Repeated reports share a case and a separate rate limit applies even for unknown names. Restoring a suspended name gives the owner an unpublished site.

**Why a second record matters.** A backup on Monday has publication A. On Tuesday the owner replaces it with B. [The ledger](../infra/scripts/ledger.sql) records B. [Restore](../infra/scripts/restore.sh) keeps only IDs in both the older snapshot and the newer record. A stays withdrawn and B must be recovered from a newer backup or published again. Check for decisions made after the latest ledger before letting visitors in.

**Review.** Why is the handle alone insufficient? It can survive a change of content or owner. Does a restored name reactivate a photo? The public route requires a current approved publication referencing that specific photo. Where does a report go? To the protected moderation queue after a deliberate browser submission.

**Evidence** — 143 backend, 7 Node and 3 Angular tests passed. The gateway exercise covered replacement, indexing consent, escaping, guest reporting and removal. Three encrypted restores passed. Confirmed readable text at four widths and verified ARM64 media permissions.
