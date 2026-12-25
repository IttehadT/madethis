# Phase 2 · Handles and hosted routing

Follow the [build guide](BUILD.md#10-phase-2-handles-lab) to run these examples. Use synthetic accounts on the local installation.

## 2.1 One canonical spelling

Open [HandlePolicy](../backend/src/main/java/org/madethis/platform/claim/HandlePolicy.java) and the [four examples](../backend/src/test/java/org/madethis/platform/claim/HandlePolicyTest.java). Read `public static Optional<String> normalize(String input)` from left to right. Other packages can call it, the class owns it, and the answer contains either one string or nothing.

1. Start with `" Ira-01 "`. The raw limit is 128 Java string units. `strip()` removes padding.
2. The two ends require a letter or number. The middle permits 1–30 letters, numbers or hyphens. Together that makes 3–32. Checking the original spelling stops the Kelvin sign in `Kay` from becoming an ASCII k.
3. Lowercase with `Locale.ROOT`. Look up the complete key in the immutable set. `ADMIN` fails, `admin-2` passes. Applying the rule twice preserves the same key.

**Try it.** What does `" 7-9 "` return? Why check case before the reservation lookup? Can a valid name be taken?

**Answers.** The key is `7-9`. Lowercasing closes the alternate-capitalization loophole. A valid spelling may already belong to someone.
