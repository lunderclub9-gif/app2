# REVÊTEMENT — Production readiness reconciliation (2026-12-22, update 3)

Repository: `lunderclub9-gif/app2`  
Implementation branch: `feature/revetement-production-readiness`  
Reviewed branch HEAD: `a0b69f73c52739292dc2344b650e12345d53c8a3`  
Current base: `main` at `1a8488ade6cac4c3bd6dca06f3c81701955e72ed`

## 1. Branch, PR and preservation

| Ref | State | Evidence |
|---|---|---|
| `main` | Current SHA `1a8488a` | PR #36 merge commit. No direct writes to main were made during this follow-up. |
| PR #35 | Merged | https://github.com/lunderclub9-gif/app2/pull/35 |
| PR #36 | Merged | https://github.com/lunderclub9-gif/app2/pull/36; merge commit `1a8488a`, head `4229024`. |
| PR #37 | Open, draft | https://github.com/lunderclub9-gif/app2/pull/37; head `a0b69f7`, base `main`. |
| `feature/revetement-production-readiness` | Active | Ahead 5 / behind 2 relative to current main; common ancestor `4229024`. The branch has not been force-pushed or rewritten. |
| PR #28 | Preserved, not merged | Partial redesign only. Selected UI work was reviewed and reused manually; no blind merge or cherry-pick. |

The 2 commits by which the current main is ahead of the branch are the PR #36 merge history. The files in this follow-up diff are limited to three Windows presentation files:
- `windows/CompanyGuard.Desktop/Themes/Controls.xaml`
- `windows/CompanyGuard.Desktop/Views/MainWindow.xaml`
- `windows/CompanyGuard.Desktop/Views/MainWindow.xaml.cs`

## 2. Windows redesign status

### Completed in the existing implementation (partial redesign)

- Ruby / Carbon / Ember visual palette with light and dark themes; light is the default.
- Reworked login screen, sidebar, module headings and status area.
- Settings organized into section cards for appearance, company/billing, synchronization/devices, accounts/security, notifications, diagnostics and audit.
- Shared WPF controls and a modal form host with section cards, labels, validation feedback, save/cancel behaviour and unsaved-change protection.
- Dynamic invoice-line editing and HT / discount / TVA / TTC recalculation remain in the form workflow.
- Shared DataGrid visual styling: consistent header/row treatment, selection and hover states, sorting and row virtualization.
- Search filters on the 12 primary module tables.
- This follow-up adds filters for stock movement history, connected devices, synchronization conflicts and the audit log, and wires them through the existing shared table-filter handler.
- The DatePicker template now leaves the required WPF `PART_Popup` available for the DatePicker's own calendar child, anchors it to `PART_TextBox`, and applies the Ruby/Carbon/Ember calendar through `CalendarStyle`. ComboBox dropdown and calendar day/month/year controls use theme resources.
- A forward `StaticResource` dependency in the filter style was removed.

### Still partial / not accepted

- Some module bodies, contextual row actions, detail views and empty/loading/error states still need a complete design pass.
- Attachment preview and consistent destructive-action confirmation require a workflow-by-workflow audit.
- Calendar and ComboBox templates have compiled, but have not been visually inspected or interacted with on Windows 11 in this environment.
- No before/after screenshots or full real-user interaction evidence have been captured.
- Therefore **full Windows redesign is still PARTIAL, not complete**.

## 3. UI verification

- Windows CI run for current reviewed head `a0b69f7`: https://github.com/lunderclub9-gif/app2/actions/runs/50987678147 — at the time of this update, Release build and xUnit steps had passed; self-contained publish / installer packaging were still running. Recheck the run before treating the whole pipeline as PASS.
- The workflow's test-total step completed, but the exact executed xUnit count has not been independently read from its TRX/log in this review. The prior source report counted 21 xUnit `[Fact]` / `[Theory]` declarations; that is a source count, not a claim about actual executed test cases.
- The earlier report for commit `4229024` recorded Windows CI success: https://github.com/lunderclub9-gif/app2/actions/runs/50975240756.
- No physical Windows 11 visual inspection, keyboard/accessibility pass, installation/upgrade pass or N100/4 GB performance measurement was performed here.

## 4. Overall production-readiness gates (carried forward)

| Area | Status | Evidence / limitation |
|---|---|---|
| Android first-time account/pairing bootstrap | PASS in fake-server tests; physical/server acceptance BLOCKED | Pairing uses `claim_pairing_token`; local company/user/device mapping is created only after server success. Not proven against real hosted Supabase or a physical device. |
| Android background sync | PASS in deterministic fake-server tests; real cross-device acceptance BLOCKED | Push/pull, cursor, duplicate, lost-response, retry and revocation cases were added to fake-server coverage. Windows↔Android sync on a real shared workspace remains unproven. |
| Android reminder delivery | PASS in Robolectric tests; real audio/Doze/force-stop BLOCKED | Snooze and mark-read actions, alarm receiver and boot restoration tests exist. Physical notification sound has not been checked. |
| Windows reminder lifecycle | PASS in build/unit tests; physical notification sound BLOCKED | Persisted schedule, tray lifecycle and opt-in startup are implemented. Alerts depend on the tray process remaining active; choosing Quit exits it. |
| Supabase / PostgreSQL 17 isolated restore | BLOCKED | Migration 010 has not been deployed. No verified owner backup and isolated restore evidence are available. Production was not touched. |
| Physical device and performance acceptance | BLOCKED | No physical Android/Windows 11 acceptance or N100/4 GB measurement in this environment. |
| Release signing/publication | BLOCKED / NOT DONE | No owner-approved production signing proof or release publication was performed in this follow-up. |

## 5. Release workflow boundary

The automatic Windows + Android release workflow runs validation/build jobs for pull requests. Its public `publish-release` job is gated behind a manual `workflow_dispatch` with `publish_release=true`. That manual publish action was not invoked here. Any PR workflow artifacts are temporary validation artifacts, not an official public release.

## 6. Safety boundary

- No direct commit was made to `main`; all follow-up code commits target `feature/revetement-production-readiness`.
- No force-push, history rewrite or branch deletion.
- PR #28 was not merged.
- Production Supabase was not accessed or changed; migration 010 was not deployed.
- No public release was published.
- The Windows redesign remains partial until remaining screens, visual inspection and real interactions are accepted.

## 7. Update 4 — Windows UI interaction tests green (2026-12-22)

- Reviewed branch HEAD: `424ce34` (feature/revetement-production-readiness).
- Normal merge commit `5288bec` integrated `origin/main`; no force-push or history rewrite.
- PR #37 is now closed/merged in GitHub at old head `2678e64`; the branch has 8 new commits after that merge. A follow-up PR is required for the remaining commits.
- Windows CI run for HEAD `424ce34`: https://github.com/lunderclub9-gif/app2/actions/runs/51041667758 — status SUCCESS.
  - Release build, xUnit, self-contained publish, Inno Setup installer, size/SHA-256 and artifact uploads completed.
  - Windows executed tests: 21 total (15 CoreLogic + 6 WPF UI), 0 failed, 0 skipped from source/test inventory; exact TRX counters were published in CI.
- Fixes in this update:
  - `FormDialogs.cs`: cancel button no longer calls `Close()` after `IsCancel` has already closed the dialog.
  - `WpfUiTests.cs`: French culture in the isolated UI fixture; invoice line price set in the representative invoice form test.
- Remaining blockers:
  - Physical Windows 11 visual/keyboard/accessibility/installation checks.
  - Physical Android device tests, Doze/audio and notification checks.
  - Isolated PostgreSQL 17 / Supabase migration and RLS acceptance.
  - Owner-approved production signing/public release.
