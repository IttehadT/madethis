# Webmail lab

Use the [build guide](BUILD.md#12-phase-6-webmail-lab). Local data is synthetic. Live routing and SMTP are off. Read the [tests](../backend/src/test/java/org/madethis/platform/mail/WebmailTest.java) alongside each example.

## 6.1 Own a private mailbox

[V12](../backend/src/main/resources/db/migration/V12__mailboxes.sql) binds a mailbox to the exact claim and owner. [Mailbox](../backend/src/main/java/org/madethis/platform/mail/Mailbox.java) uses both IDs when reading. A guessed message ID yields the same failure as an expired one. The service locks a mailbox before counting bytes, preventing two deliveries from taking one slot. New messages may displace the oldest eligible copies. In-flight mail remains protected.

**Review.** Why use a claim ID? Why count bytes? Does webmail spend the verification allowance? A claim ID cannot transfer old mail to a later owner, a character can occupy multiple UTF-8 bytes, and webmail has separate accounting. On the first build Maven needs network access to cache the mail runtime and HTML parser.

**Checked** — Six tests passed with V12, account isolation, redacted message formatting, UTF-8 limits, oldest-message pruning and independent account-mail usage.

## 6.2 Verify forwarding

[MailRouting](../backend/src/main/java/org/madethis/platform/mail/MailRouting.java) locks the owner's claim, reserves two resources and increments the mail revision. [RouteWorker](../backend/src/main/java/org/madethis/platform/mail/RouteWorker.java) asks the provider to verify one inbox and checks the response independently. The local verification button models the external mailbox click. Only READY can become ACTIVATING. The exact Worker rule must be read back before ACTIVE. Disconnect before replacing a destination. If provider ownership is uncertain, stop and review the account inventory.

**Review.** Who verifies delivery ownership? Can a replay create a second rule? Does external DNS change mail? The provider supplies verification, a stale revision fails, and the two features maintain independent versions.

**Checked** — Seven checks passed including V13, refusal before verification, exhausted capacity, repeated activation, DNS independence and removal. Cloudflare stayed disconnected.

## 6.3 Authenticate the Worker

The [Email Worker](../infra/email-worker/worker.mjs) reads the SMTP envelope. A sender could put someone else's address in a visible To header. [Spring](../backend/src/main/java/org/madethis/platform/mail/WorkerSecurity.java) accepts only three credentialed POSTs at the configured domain. The timestamp lasts 60 seconds and the event resolution lasts 90 seconds. Set the same high-entropy key in Worker secrets and in the protected backend environment only. The developer preview has no enabled external ingress.

**Review.** Why a separate credential? Why an event ID? Why a revision? Browser cookies cannot act as a Worker, the ID lets the database recognize retries, and the revision rejects decisions from an earlier routing configuration.

**Checked** — Eight Spring and two Worker checks passed including denial of anonymous, browser, expired and mismatched events, as well as replay-safe storage.

## 6.4 Parse bounded MIME

[MimeText](../backend/src/main/java/org/madethis/platform/mail/MimeText.java) walks a message’s parts. Imagine a letter, a formatted version of it and a PDF. We prefer the plain letter, extract text from HTML when needed and mark omitted files. A Java byte array holds at most 2 MiB of raw input. The stored UTF-8 text limit is 64 KiB. Trimming backs up to the start of the last incomplete character. The server discards raw bytes. A failed parse leaves an omission notice.

**Review.** What runs scripts? Nothing in this parser. Why exclude transit headers? They change between attempts. What if two messages have the same ID? Compare stable fields within 15 minutes and keep distinct or incomplete content.

**Checked** — Ten focused backend checks passed, including HTML, attachments, UTF-8 and redelivery.

## 6.5 Forward once per decision

[The Worker](../infra/email-worker/worker.mjs) asks [Inbound](../backend/src/main/java/org/madethis/platform/mail/Inbound.java) for permission before forwarding. A full website inbox still allows a verified forward. Spring locks the alias, follows a matching duplicate to the original event and records FORWARDING before returning a permit. Only the original stream is submitted to Cloudflare. One refresh can renew a stale permit on the same route. A missing report ages into UNCERTAIN. Investigate it before any manual resend.

**Review.** Why two statuses? Storage can fail independently. What does a timeout prove? Only that a result is missing. What if resolution fails temporarily? Propagate the outage so the provider can retry. Delivery remains unguaranteed.

**Checked** — Twelve backend and four Worker checks passed locally, including full storage, lost responses, refresh, deactivation and outages.

## 6.6 Read private messages

[Webmail](../frontend/src/app/features/mail/webmail.ts) opens on demand. After claiming, complete the security check, open Webmail, verify a synthetic destination, simulate verification, confirm activation and receive a sample. [MailReader](../backend/src/main/java/org/madethis/platform/mail/MailReader.java) fetches up to 21 summaries to show 20 and decide whether Next is needed. Opening a row reads one body and marks it read via a separate protected PATCH. Deletion requires a second click. Inspect usage and automatic removal counts after refreshing. A local phone-width [browser exercise](../frontend/e2e/webmail.lab.ts) repeats the flow.

**Review.** Who supplies the owner ID? The signed-in session. Why use interpolation? It displays text safely. When do expired copies disappear? Reads exclude them immediately at 90 days, then a background batch deletes them.

**Checked** — Thirteen focused Spring checks, lint and the 390 px Edge mailbox exercise passed.

## 6.7 Review a recipient

[Compose](../backend/src/main/java/org/madethis/platform/mail/Compose.java) reuses one validation method for plain text. In a reply to the sample, choose the sender or team address, then review. Java compares the recipient to the owner's stored original and derives the reply reference there. The [editor](../frontend/src/app/features/mail/compose.ts) holds a draft only in memory. Closing its view removes the draft. The first lint pass caught an output called close colliding with a DOM event. Renaming it discarded and implementing OnInit made its purpose explicit.

**Review.** Where does From originate? The active claim. Why reject unknown fields? A supplied CC or attachment cannot silently change the contract. Does review submit mail? No.

**Checked** — Fourteen focused backend checks passed. Lint and Angular build passed after fixing the event name.

## 6.8 Reserve a send

[Outbox](../backend/src/main/java/org/madethis/platform/mail/Outbox.java) locks the claim, then a single budget row. Two tabs repeating the same key observe one receipt. A changed payload conflicts. The private message, request digest and reservation commit together. Delete the Sent copy and its charge still counts against the rolling 24-hour and 31-day windows. Only the local simulation accepts work in this checkpoint.

**Review.** What happens if a save fails? The whole transaction rolls back. What does 202 mean? The job exists. Can you recover a lost response? Retry the exact review under its original key, or check Sent before starting again.

**Checked** — Sixteen focused backend checks, lint and build passed. Concurrent retries charged once. Consent, deletion, suppression and monthly limits were exercised.

## 6.9 Reconcile relay outcomes

[Delivery](../backend/src/main/java/org/madethis/platform/mail/Delivery.java) commits SUBMITTING before calling [UserMailSender](../backend/src/main/java/org/madethis/platform/mail/UserMailSender.java). Imagine a relay accepting a letter just before the network disconnects. A retry might deliver twice. Keep UNCERTAIN until evidence arrives. Only definite temporary failures retry after one and five minutes, at most three attempts. Every attempt consumes the physical budget. Read the [operator checks](OPERATIONS.md#webmail-operator-checks) before any live trial.

**Review.** Does ACCEPTED mean delivered? No, the provider took responsibility. What does a complaint do? It suppresses the destination and pauses the sender. What if the app restarts during submission? Expired SUBMITTING work becomes UNCERTAIN.

**Checked** — Nineteen backend checks, lint and a mobile Edge reply through the local relay passed. Real SMTP and provider feedback remain unverified.
