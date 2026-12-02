# Flyway baseline policy

## Rolling view counts (V35.4.1)

Apply V35.4.1 after V35.4 and before V35.5. Each account and content pair keeps its last counted instant in UTC. An eligible view advances the receipt and the cumulative count in one database transaction. The community post receipt also retains its Seoul calendar date for compatibility with the previous application.

Older post receipts recorded only the Seoul date. Migration uses the final microsecond of that date, capped at migration time. A legacy reader may therefore wait up to one extra day for their first eligible count. Historical counts remain intact. Activities and recruitments had no reader history, so their windows start with the first eligible request after the rollout. The app counts activity views on the authenticated POST, recruitment views on the authenticated detail GET, and community post views on detail GET from authenticated non-authors.

## Baseline

This service onboards an existing, Hibernate-managed schema to Flyway while also supporting an empty MySQL database.

- `V0__Initial_schema.sql` is the immutable schema snapshot from the entity model immediately before the report update.
- On an empty MySQL database, Flyway executes `V0` and then the report-domain delta in `V1`.
- Normal deployments require Flyway history on non-empty databases. For a verified, pre-Flyway database matching V0, set `SPRING_FLYWAY_BASELINE_ON_MIGRATE=true` for the initial migration only. Remove the override after confirming the migration history.
- The existing database must match the pre-update entity model before V1 is deployed.
- All schema changes after this rollout must be added as immutable, sequential migrations.
- `V2__Report_multiple_evidence.sql` adds the report-to-evidence 1:N table, backfills each legacy evidence key, and removes the obsolete single-evidence column.
- `V6__Withdrawn_user_relationship_cleanup.sql` removes stale tag/follow relationships for already-withdrawn users and indexes inbound follow lookups.
- `V12__Add_campus_to_education.sql` adds an optional legacy-compatible campus reference to education and enforces that the selected campus belongs to the stored institution.
- Local and test H2 profiles disable Flyway because their disposable schema is created from JPA entities; the migration SQL targets MySQL.

Do not edit an already deployed migration. Add a new sequential migration instead.

## V21/V22: verified phone and gifticon contact snapshots

- V21 stores account phone verification, hashed one-time challenges and serialized SMS quotas. Existing users start with no phone and no verification.
- V22 adds nullable order-time buyer/recipient phone snapshots. Existing order contacts are not reconstructed.
- These migrations supersede the unapplied, conflicting V18/V19 from alternatives #304/#305. The current V18 and V19 checksums remain unchanged.
- Run the production phone configuration preflight and confirm SENS and frontend readiness before deploying.

## V18: comment content capacity (priority rollout)

- `V18__Expand_comment_content.sql` expands `comments.content` from TINYTEXT to TEXT, preserving existing comments and matching the API's 5,000-character limit for multibyte input.
- Deploy this server-only fix first. Before merging the later, mutually exclusive gifticon PRs #304/#305, rebase the chosen PR and renumber its still-unapplied migrations after the latest migration on main. Recheck the latest catalog at merge time; never edit this V18 after deployment. The community upload retry PR follows separately and has no schema migration.
- Validate the migration and long Korean/emoji comment creation and editing on MySQL before deployment. H2 tests cover preservation and the SQL change but do not emulate MySQL's TINYTEXT byte limit.

## V19: Konkuk 2026 majors

- `V19__Refresh_konkuk_2026_majors.sql` aligns Konkuk University's Seoul undergraduate catalog with the 2026 admissions list (58 general units and four international-college departments). It retains existing major IDs and user references, marks eight legacy/non-recruitment rows inactive, renames the existing chemical-engineering row, and inserts five missing rows. The majors API must filter `is_active` to hide preserved legacy rows.

## V15/V16: report reopening and portfolio subtitles

- `V15__Allow_multiple_report_cases_per_target.sql` preserves existing report cases and submissions. It replaces the lifetime target uniqueness constraint with a generated-column unique index for RECEIVED cases only. Resolved/rejected cases remain available as history. The old index is replaced in one ALTER statement.
- `V16__Add_portfolio_subtitle.sql` adds one nullable VARCHAR(50) subtitle column; existing projects retain NULL.
- The earlier PR-only V3/V6/V7/V8 scripts were never part of main and collide with deployed versions. Their necessary deltas are consolidated above; the duplicate campus-column script is removed because V12 already supplies the column and institution/campus foreign key. Existing V0–V14 scripts are unchanged.
- Legacy education rows may still have no campus. New/update API requests require a campus; the entity and database remain nullable for existing data.
- Local H2 tests resolve the full catalog through Flyway to detect duplicate versions even though application tests disable migration execution. Apply and validate the new SQL against MySQL before deployment.

## V14: separate onboarding from the approval notice

- `V14__Separate_signup_completion_notification.sql` adds `verification_complete_notified` to `user_profile` without changing `initial_setup_completed` or account approval status.
- Existing ACTIVE/SUSPENDED users who completed initial setup retain HOME behavior. Optional bio/image/tag values are not used to infer onboarding completion.
- New and pending users start with notification=false. Login records notification=true only after approval, onboarding completion, and successful access/refresh session creation.

## V13: remove phone numbers and deliver gifticons by email

- `V13__Remove_phone_numbers_and_use_gifticon_email.sql` preserves users, credentials, statuses, points, purchase IDs, and export/processing state. It removes `users.phone_num`, `gifticon_purchases.buyer_phone`, and `gifticon_purchases.recipient_phone`, including stored phone values.
- `buyer_email` expands from 200 to 255 characters, matching signup email validation. Existing snapshots take precedence; missing snapshots use the user's email when available.
- `recipient_email` is backfilled only for orders without an explicit recipient phone or with a recipient phone matching the buyer snapshot (falling back to the user's phone only if the snapshot is absent). Spaces and hyphens are ignored when comparing. Other recipients remain NULL; no email address is guessed.
- The exporter includes these unresolved orders with `deliveryStatus=EMAIL_REQUIRED`. Admins must confirm the intended recipient's email before external purchase/delivery. `buyerEmail` is a contact address, not a substitute recipient address.
- Already exported orders retain their batch and delivery state. Existing READY batches continue their normal retries; cached spreadsheets using the old columns are rebuilt in email format before sending. SUBMITTED/LEGACY_UNKNOWN batches are not queued again. Previously sent spreadsheets must be reconciled separately before continuing fulfillment.
- Stop old application instances and export jobs before migrating because old versions still depend on the removed columns.

The single-column phone unique index is removed by MySQL when the column is dropped ([MySQL ALTER TABLE documentation](https://dev.mysql.com/doc/refman/8.4/en/alter-table.html)). Historical `V0` retains its original schema and checksum; empty databases execute through V13 to reach the new schema.
