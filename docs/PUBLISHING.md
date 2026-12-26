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
