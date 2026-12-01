# Verification record

## In-app payment reminders - November 30, 2026

Implements the TA's five reminder requirements: eligible group-member sending,
a received-reminders inbox, sender/amount/group display, explicit read/unread
controls, and persistent Firestore storage. No financial formulas, existing
records, Firestore rules/indexes, or dependencies changed.

| Check | Result |
| --- | --- |
| App and instrumentation APK builds; strict lint | PASS |
| Java unit tests | PASS: 141 tests, zero failures/errors (9 reminder tests) |
| TypeScript contract and financial validation tests | PASS: 9 tests |
| Backend Auth/group/financial/reminder emulator suites | PASS: 42 tests |
| Diagnostic server read and infrastructure permission checks | PASS |
| ReminderDemoTest on Pixel 9 API 35 | PASS: real two-account send/inbox/read/unread flow |
| Complete Android instrumentation suite on Pixel 9 API 35 | PASS: 37 tests, zero failures |
| Full app force-stop/relaunch | PASS: sender, amount, and read state retained; unread restored |

The reminder backend suite covers auth/profile readiness, current membership,
self/zero/reversed debt, stale revisions, spoofed fields, concurrent send retries,
recipient privacy, immutable financial/group data, explicit read-state retries,
default-deny client reads/writes, complete inbox ordering across groups, and
historical messages after payment and group deletion. Java tests cover malformed
wire data, exact saved retries, double taps, account changes, stale callbacks,
refresh errors, and preservation of pending writes during profile revalidation.

The UI demo creates synthetic Alice/Bob accounts and a shared $50 dinner with a
$25 debt, confirms sending as Alice, navigates through the groups list to Bob's
inbox, checks the required labels, marks read, recreates the Activity, signs out/in,
marks unread, and verifies the ledger is still revision 3 with one expense and no
settlements. A separate device UI check force-stopped and relaunched the entire
app with the emulator suite running and confirmed read-state persistence.
Screenshots: [send](images/reminder-send.png),
[unread](images/reminder-unread.png), [read](images/reminder-read.png).

Self-review checked authorization, transaction/replay semantics, account/lifecycle
handling, and financial isolation. A review finding was fixed before submission:
temporary profile revalidation must hide private content while retaining an
ambiguous pending mutation. A dedicated regression test covers that behavior.
The complete-inbox query deliberately assumes small course-project datasets.
Initial attempts on the saved Medium Phone AVD failed on local networking/device
startup; successful device verification used the reference Pixel 9 AVD.

Commands used (Firebase emulators running for device and backend tests):

```bash
npm run check:contracts
GCLOUD_PROJECT=demo-splitsmart FIRESTORE_EMULATOR_HOST=127.0.0.1:8080 FIREBASE_AUTH_EMULATOR_HOST=127.0.0.1:9099 node --test functions/test/identity-groups.emulator.test.cjs functions/test/balances-ledger.emulator.test.cjs functions/test/settlements.emulator.test.cjs functions/test/reminders.emulator.test.cjs
./gradlew :app:assembleLocalDebug :app:assembleLocalDebugAndroidTest :app:testLocalDebugUnitTest :app:lintLocalDebug --offline
adb install -r app/build/outputs/apk/local/debug/app-local-debug.apk
adb install -r app/build/outputs/apk/androidTest/local/debug/app-local-debug-androidTest.apk
adb shell am instrument -w -e class edu.usc.splitsmart.reminders.ReminderDemoTest edu.usc.splitsmart.local.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w edu.usc.splitsmart.local.test/androidx.test.runner.AndroidJUnitRunner
```

## Recipient-created settlements - November 11, 2026

Branch `feature/history-monthly-summary`, based on merged `main` at `937c64d`.
`SettlementDraft` gains optional `payerId` (absent = acting user), so either party
may record an offline payment. The actor must be the payer or payee; payer and payee
are fixed after creation, and edits change only amount and note. The debt limit
applies in the recorded direction, with the original amount added back on edit.
The stored-settlement reader in `ledger.ts` now accepts creator = payer or payee.
`SettlementIntent` appends `payerId`, and older seven-entry saved state still restores.

| Check                                            | Result                               |
|--------------------------------------------------|--------------------------------------|
| App and instrumentation APK builds, strict lint  | PASS                                 |
| Java tests                                       | PASS: 83 tests, zero failures/errors |
| TypeScript contracts and financial validation    | PASS: 9 tests                        |
| Firebase emulator suites                         | PASS: 35 tests                       |
| Full Android instrumentation, API 35 Pixel 9 AVD | PASS: 11 tests                       |

New emulator coverage: recipient-created success with the ledger still readable,
non-party creator rejected, above-debt and wrong-direction amounts rejected,
debtor cannot edit the recipient's record, party changes on edit rejected, amount
edit succeeds, and an omitted `payerId` on edit keeps the stored payer. The earlier
payee-change test was rewritten because payee changes are now rejected by design.
`BalancesScreenTest.balanceNavigationRefreshEditsDeletionAndRotation` timed out once
on the AVD and passed on rerun; it does not exercise settlement code. No migration
is needed: all existing settlements have creator = payer, which remains valid.

## Group history, search and monthly summary (F17–F21) - November 4, 2026

Branch `feature/history-monthly-summary`, based on merged `main` at `50002a1`.
`HistoryProjection` merges the coherent ledger into history items (settlements
titled "Settlement", no category, payer/payee involved), applies case-insensitive
title/note search, AND-combined type/category/member filters (category excludes
settlements) and the SCHEMA.md (createdAt, type, recordId) ordering. Monthly
summaries use immutable localDate, include all five categories and exclude
settlements. `DefaultHistoryService` follows the balance service's session,
cancellation and worker-thread protocol. The group page hosts the history section;
read-only settlement detail and monthly summary screens were added. History and
summary reload FRESH on resume and after child results.

| Check                                            | Result                                                              |
|--------------------------------------------------|---------------------------------------------------------------------|
| App and instrumentation APK builds, strict lint  | PASS                                                                |
| Java tests                                       | PASS: 75 tests, zero failures/errors (18 new HistoryProjectionTest) |
| TypeScript contracts and financial validation    | PASS: 8 tests                                                       |
| Firebase emulator suites                         | PASS: 30 tests                                                      |
| Full Android instrumentation, API 35 Pixel 9 AVD | PASS: 11 tests                                                      |

Projection tests cover item shape, newest/oldest ordering with cross-collection
ID ties, each filter, AND combination, null notes, the CONTRACTS.md monthly
fixture, localDate month boundaries, all-zero categories and overflow. Manual QA
used three synthetic members with two expenses and one settlement, checking each
filter, sorting, detail navigation, creator-only settlement editing, rotation,
and immediate updates after expense create/delete and settlement edit. No server
code, schema or rules changed.

## Complete balance demo and recorded settlements - November 4, 2026

Branch `feature/settlements-live-balances`, based on merged `main` at `41d912f`.
The separate settlement list uses faint dividers and creator-only edit icons.
Payment forms support create/edit/confirmed delete. Expense detail now adds the
missing editor while retaining the previous creator-only delete action. Balance
pages update on return and through foreground group-revision subscriptions.

| Check | Result |
| --- | --- |
| App and instrumentation APK builds, strict lint | PASS |
| Java tests | PASS: 57 tests, zero failures/errors |
| TypeScript contracts and financial validation | PASS: 8 tests |
| Firebase emulator suites | PASS: 30 tests |
| Full Android instrumentation, API 33 Pixel 4 AVD | PASS: 11 tests |

The full demo regression verifies $10 + $5 - $4 = $11 pairwise debt, the reciprocal
Bob view including an independent Carol debt, same-pair offset without transitive
simplification, separate $15 receivable/$4 payable totals, and another group's
$100 debt not affecting that group. It creates/edits/deletes settlements through
actual XML forms, hides another member's edit icon, preserves credits after a
settled expense is deleted, and creates/edits/deletes an expense through actual
screens. No manual Refresh button is used. Three SDK expense mutations are also
observed while the balance page remains open, proving foreground invalidation
rather than only reopen behavior.

State tests cover rotation/process recreation, immutable request replay after
ambiguous results, conflicts preserving dirty drafts, and unrelated read failures
not discarding unknown writes. Live-refresh tests cover coalescing in-flight
revisions, listener detachment and SDK session invalidation before queued worker
publication. New near-range settlement preview coverage permits an unbounded
replacement-debt intermediate while retaining bounded recorded/final ledgers.

Backend tests cover authoritative debts, actor-derived payer/creator, immutable
metadata, creator/member/outsider permissions, replacement debt with original
removed, overpayment, self-payment, common revision/concurrency guard, success and
error receipt replay/mismatch, ledger boundaries, group deletion and malformed
stored data. Both expense and settlement writers use the common transaction
runner and full financial snapshot.

Review also exposed preexisting percentage remainder and Java multiplication
issues. Both languages now allocate leftover cents to largest fractional remainder
with UID tie-break, using exact intermediates. Regression examples include one
cent at 10/90 percent, multiple leftovers, ties and maximum supported money.
Historical records with incorrect percentage allocations fail explicitly; a
reviewed reconciliation would be required before a deployment containing them.
Existing equal-split UI data remains compatible. No migration or deployment ran.

Visual QA inspected the settlement list/edit icon, payment form and separate
balance totals using synthetic Alice/Bob/Carol/David identities. Screenshots and
planning notes remain in ignored `tmp/settlements/`. Local tests use loopback
Firebase emulators and the installed API 33 AVD; cloud, physical-device and other
API-level runtime validation are not claimed. The app continues to target API 26
minimum, enforced by strict lint.


## Group balances (catalog feature 4) - November 3, 2026

Implemented on `feature/group-balances`, from `main` at `f48e3d0`.
Open a group and select **View balances**. The read-only screen shows amounts to
pay/receive and every other member, including zero balances. Refresh and resume
read the current coherent ledger. Offline settlements are included as source
records; settlement creation/edit/delete screens and APIs remain future work.

| Check | Result |
| --- | --- |
| Local app and instrumentation APK builds | PASS |
| Java unit/contract tests | PASS: 34 tests, no failures/errors |
| Strict Android lint | PASS |
| TypeScript contract checks | PASS: 3 tests |
| Firebase emulator regressions | PASS: 19 tests, including ledger authorization, integer money and malformed-data rejection |
| Full Android instrumentation | PASS: 6 tests on API 33, including existing identity/group/diagnostic flows |
| Larger text | PASS: 3 balance tests repeated with font scale 1.3 |

Calculator coverage includes canonical expense/payment examples, creator/payer
separation, reciprocal pair netting without transitive simplification, signed
credits after expense removal, all other members including zeros, deterministic
ordering, malformed ledgers and contract bounds. Intermediate totals above Java's
long range remain exact until final range checks. Service tests verify queued
worker/delivery behavior, read source/revision, transport errors, invalid scope,
range failure, cancellation, and SDK session changes preceding observer delivery.

Ledger tests use real Auth/Firestore/Functions emulators with synthetic integer
expense/share/settlement fixtures. Both collections are read in one transaction;
unsupported schemas or malformed amounts fail the whole ledger. Wire decoders
reject partial financial arrays and noncanonical money; the new settlement decoder
also rejects unknown fields. Existing canonical string expense storage is read
for compatibility; this feature does not migrate the earlier expense writer.

The Android balance flow exercises group-detail navigation, initial totals/member
names, expense edit plus manual refresh, rotation/reopening, maximum supported
amount display, deletion returning to settled state, missing scope and back
navigation. Screenshots were inspected with large text; planning notes and images
stay in ignored `tmp/balances/`.

The full suite reproduced an existing lifecycle race: a paused group screen could
redirect over the next registration while its old transition was still STARTED.
Protected screens now defer account redirects until RESUMED, suppress duplicate
redirects, and still clear private content immediately. The formerly failing
partial-registration recovery flow passed in the full instrumentation rerun.
Timeouts now capture a screenshot and the actual resumed activity/status.

Performance sample: Apple Silicon macOS host, Android 13/API 33 Pixel 4 AVD,
JBR 21.0.11, 500 synthetic expenses with three members, ten warmups and twenty
samples. Local calculator median was 1.34 ms and p95 3.07 ms, below the 250 ms
target. This measures calculation only, with no network or database I/O. It does
not establish 500-transaction server-refresh or cold-start recovery latency.
No cloud deployment, live credentials, physical-device test, or API 26/35 run was
performed for this feature. The emulator font setting was restored after visual QA.

Reproduce with the README prerequisites, an installed SDK and running AVD:

```bash
npm ci
./gradlew :app:assembleLocalDebug :app:assembleLocalDebugAndroidTest :app:testLocalDebugUnitTest :app:lintLocalDebug
npm run check:contracts
npm run check:emulators
npm run check:android
```


## User/group management and X01 — November 2, 2026

Scope is catalog section 1 and password reset X01. X06 and all financial, history,
summary and other optional features remain unimplemented. Started from merged
`main` at `61ad650` on `feature/user-groups-password-reset`.

| Check | Local result |
| --- | --- |
| Android app + test APKs | PASS: `:app:assembleLocalDebug :app:assembleLocalDebugAndroidTest` |
| Java unit/compatibility tests | PASS: `:app:testLocalDebugUnitTest`, 13 tests, no failures/errors/skips |
| Strict Android lint | PASS: `:app:lintLocalDebug`, warnings treated as errors |
| TypeScript contract build/checks | PASS: `npm run check:contracts`, 3 compatibility checks |
| Firebase emulator feature tests | PASS: `npm run check:emulators`, host/rules diagnostic plus 11 tests including nested cases |
| Android SDK and screen integration | PASS: `npm run check:android`, 3 API 35 instrumentation tests |

The Java tests cover exact USC domain and ASCII ID validation, queued callbacks,
Auth success/profile failure with profile-only retry, cancellation, session changes,
login/logout, reset-email confirmation/transport errors, and cancellation racing
a child callback without lock-order deadlock. Shared fixture tests
still cover all v1 wire definitions and immutable collection ownership.

The backend tests exercise real Auth/Firestore/Functions emulators: duplicate email,
competing USC ID claims, partial registration, private fields and denied direct
writes, multiple groups, owner/member/outsider permissions, registered email lookup,
stale concurrent revisions, success/error receipt replay and payload mismatch,
member receipt replay while Auth lookup is unavailable, DELETING exclusion, cleanup
of 250 synthetic child documents across bounded batches, duplicate cleanup delivery,
and Firebase reset action application followed by old/new password login checks.
Synthetic expense/settlement fixtures verify deletion only; no financial algorithms
or financial APIs are implemented.

The Android integration tests use the real composition root and SDK adapters. They
cover registration, profile/name changes, group creation/replay, member addition,
membership projection, stale revisions, reset requests, deletion and signed-out
access. The XML screen test follows registration → groups → creation/details →
profile → logout → reset → login, then recovers a second account after a duplicate
USC ID rejected its profile. The screen regression also rotates after editing both group fields and verifies
the unsaved values survive a fresh server read. Registered and unknown USC emails
produce the same reset confirmation through both the SDK and screen. Test
screenshots contain synthetic identities only.

Pre-PR verification fixed an emulator API-key format rejected by the Functions
SDK, resource/lint issues, Auth lookup dependency during receipt replay, navigation
that could discard pending mutation intent, and stale private screen text after
access loss. A cross-thread parent/child cancellation regression was added during
PR review, with child cancellation moved outside the parent lock. Codex review identified two P2 findings: dirty group fields lost during lifecycle
refresh and unknown-account reset responses revealing account existence. Saved
form drafts and reset-specific normalization address these findings, with Android
regression coverage. The final follow-up review and remote CI results belong to the PR;
local results alone do not establish a GitHub check's status.

## Environment and reproduction

- macOS Apple Silicon; JDK 21.0.8; Java source/target 17; Gradle 8.11.1; AGP 8.9.2.
- Android SDK/build tools 35; API 35 Android 15 arm64 AVD.
- Node 22.12.0, npm 10.9.0, Firebase CLI 14.22.0; demo project `demo-splitsmart`.
- Auth, Firestore and Functions emulators use loopback; the AVD uses `10.0.2.2`.

Use the README prerequisites, start an API 35 AVD and stop other Firebase suites:

```bash
npm ci
./gradlew :app:assembleLocalDebug :app:assembleLocalDebugAndroidTest :app:testLocalDebugUnitTest :app:lintLocalDebug
npm run check:contracts
npm run check:emulators
npm run check:android
```

The combined emulator checks start/stop their own suites. With a persistent suite
instead, seed the diagnostic fixture and run `connectedLocalDebugAndroidTest`.
Generated reports live under `app/build/reports`, JUnit XML under
`app/build/test-results` and `app/build/outputs/androidTest-results`.

## Limits

- No cloud deployment, live email delivery, billing, signing or real-project
  connectivity was exercised. Cloud setup must enable the email/password provider,
  deploy the reviewed rules/indexes/functions and configure the matching region.
- Deletion uses a durable job and retry-enabled event trigger. Production operators
  must monitor stalled jobs and re-drive cleanup if the platform retry window expires;
  no public administrative cleanup endpoint is exposed.
- Only API 35 on the reference AVD was exercised. API 26–34, physical devices,
  other sizes, and native Windows execution remain unverified locally.
- No 500-transaction benchmark, financial algorithm, cross-group summary or X06
  behavior is claimed by these tests.

## Earlier baseline evidence

The November 1 infrastructure checks verified wrapper checksums, local/cloud
compilation (cloud used synthetic properties only), emulator routing, and the
signed-out diagnostic read. The November 2 contract baseline added 5 Java and 3
TypeScript shared-fixture checks. Those commits intentionally contained no product
implementation; the feature results above supersede that limitation for this scope.


## Recurring bills verification - December 1, 2026

This section adds current recurring-bill coverage to the earlier baseline record.
Local verification used the existing API 33 Android 13 arm64 Pixel 4 AVD, the
pinned Android build toolchain, and the demo Firebase emulators. No cloud resources
were deployed. New dependencies were not required.

- Android local debug build, all 160 JVM unit tests, and lint passed.
- TypeScript build and all 11 contract/calendar tests passed.
- The complete Firebase emulator suite passed all 50 tests/subtests. Coverage
  includes creator/member authorization, read-only queries, stable pagination,
  immutable prepared defaults, exact retry replay, concurrent post/skip/end/edit,
  financial overflow rollback, revision exhaustion, deleted expense links and
  restart-safe cleanup of nested recurring records.
- The complete Android run passed the 37 existing regression cases after fixing
  an offscreen split-selector click in Feature3EspressoTest. Its new recurring
  test initially selected the previous list Activity before detail navigation
  finished; the failure screenshot showed the correct member detail screen.
  The helper now distinguishes list and detail modes. The corrected recurring
  scenario passed in focused reruns, including the final labeled-field UI.
  All 38 instrumented cases therefore have passing coverage across these runs;
  a full 38-case run was not repeated after the test-only helper correction.

The real two-account recurring scenario checks create-form and review-form
recreation, no debt before posting, an occurrence-only amount override, unchanged
saved defaults, one posted expense, pause/resume, live list updates and a second
client posting while a review remains open. It verifies a member cannot edit or
review a due, unposted bill and that unposted schedules do not affect balances.
Calendar boundaries and multi-date pause backlogs use deterministic unit/backend
clock fixtures rather than waiting for calendar dates on a device.

Screenshots of empty/list, creation/date preview, review/shares, posted/paused,
second-client resolution, and member-only states were captured and visually
inspected. Date and time-zone fields use persistent Material labels. Screenshots
are copied to the device Download directory as recurring-*.png. Test-emulator
animation settings were temporarily disabled for the software-rendered device
run and restored afterward.

Reproduce focused device coverage with Firebase emulators running:

```bash
./gradlew :app:connectedLocalDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=edu.usc.splitsmart.recurring.RecurringBillsScreenTest
```

API 35, physical devices, production Firebase authorization/connectivity,
notifications and automatic posting were not exercised for this feature. The
first release requires explicit creator review and posting.
