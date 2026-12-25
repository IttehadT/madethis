# Webmail lab

Use the [build guide](BUILD.md#12-phase-6-webmail-lab). Local data is synthetic. Live routing and SMTP are off. Read the [tests](../backend/src/test/java/org/madethis/platform/mail/WebmailTest.java) alongside each example.

## 6.1 Own a private mailbox

[V12](../backend/src/main/resources/db/migration/V12__mailboxes.sql) binds a mailbox to the exact claim and owner. [Mailbox](../backend/src/main/java/org/madethis/platform/mail/Mailbox.java) uses both IDs when reading. A guessed message ID yields the same failure as an expired one. The service locks a mailbox before counting bytes, preventing two deliveries from taking one slot. New messages may displace the oldest eligible copies. In-flight mail remains protected.

**Review.** Why use a claim ID? Why count bytes? Does webmail spend the verification allowance? A claim ID cannot transfer old mail to a later owner, a character can occupy multiple UTF-8 bytes, and webmail has separate accounting. On the first build Maven needs network access to cache the mail runtime and HTML parser.

**Checked** — Six tests passed with V12, account isolation, redacted message formatting, UTF-8 limits, oldest-message pruning and independent account-mail usage.
