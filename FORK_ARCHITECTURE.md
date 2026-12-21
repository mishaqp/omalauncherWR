# OML + Eta

WR.66 merges [Omalauncher 1.22.0 through c4b3b4aa](https://github.com/SimonSchubert/omalauncher/commit/c4b3b4aa2d4d356571f8fbbc52682cb375152abf) into
[WR.65.1](https://github.com/mishaqp/omalauncherWR/tree/archive/wr65-hyprland).
Git retains both parents. Start with [the upstream architecture](docs/ARCHITECTURE.md)
for the compositor, widgets, startup and Linux runtime.

## WR.79 search bar editor

The common format lives in `bar/BarDesign.kt`. Keep it independent of Compose,
Android and model providers. Read the original WR.78 fields unchanged and omit
default extensions on write. Validate colors, dimensions, button counts and
actions here. `ui/home/PromptBarSettings` stores the enabled flag, active design,
named presets and image index separately. Hiding the bar keeps the design.

`ui/settings/BarEditor`, `eta/EtaBarRequest` and `EtaV4ChatBody` use the same
design. The manual editor and chat show `PromptBarSample` before applying.
The chat draft replaces local references with placeholders. Resolve those on
the device and check again before Apply. Only a touch on a live button can
dispatch a shortcut. Look up exact Android components with their profile.
Require a unique personal match for package-only references.

`ui/home/BarImages` decodes bounded, static data off the main thread. The
private gallery in `noBackupFilesDir/bar-images` contains re-encoded copies.
Never put image bytes, file paths or URI grants in a style. A system restore
can bring back settings without their files. Retain the designs and let the
user replace missing images. Protect active and saved images against removal.

`BarSurface` and `BarButtons` serve the preview, home, drawer and side rail.
Exercise tap, long press, narrow layouts, disabled search, rotation, unreadable
colors, missing apps and reopening the gallery. Run the Android 17 UI suites
with `-PetaUiTests=true` including `BarStudioUiTest`, `BarImagesTest`,
`BarAppSelectionTest` and `EtaComposeUiTest`.

WR extends OWL 35 with optional panel controls at level 36. Keep personal
shortcuts and local photos outside the panel language. Check the upstream
level before the next merge and reconcile new syntax and feature gates in
`Schema`, `Compiler`, `LangTest`, the panel guide and Eta workshop hints.

## WR.78 search and interrupted replies

Upstream [7ae5f554](https://github.com/SimonSchubert/omalauncher/commit/7ae5f554eefcd2339e643f8dbbdd9bc03f0ed3f3)
adds OWL 35 panel bar styles. Keep the explicit submit and current selection
checks in `PromptBar`. A personal `PromptBarSettings` override takes precedence
over a panel. Resetting it restores upstream styling without rewriting OWL.
When hidden, remove the input from composition, clear outstanding focus and
speech requests, and test the app drawer with both values of the recents setting.
Check portrait, landscape, large type and a hardware keyboard.

`EtaChatActivity.promptBarIntent` seeds a new draft. The complete chat renderer
offers an explicit Apply action for a validated `oml-bar` block in an answer.
The original form includes bounded numbers, fixed font choices and opaque RGB
colors. No OWL program, script or URL is run to render a sample.

`EtaReplyAutosave` coalesces API text while it changes. `EtaConversationArchive`
uses a separate encrypted file keyed by conversation and target, with revision
and recipient checks. Do not copy this UI fragment to the wire history, an
automatic retry, a tool receipt or diagnostics. A new transcript revision
supersedes it. Check cancellation, retry within the same revision, stale writes,
profile changes, process restart, and explicit deletion. Keep existing API
and CLI approval gates when merging provider changes.

## WR.77 store, chat and rendering

The second parent of the store merge is [cdd59a13](https://github.com/SimonSchubert/omalauncher/commit/cdd59a136d06ed3935ef4dd6596852a7f01c5351).
Keep upstream’s wallpaper picker, catalog checks and optional companions. Preserve
WR’s home-page choice and check the existing swipe-up binding when testing
a drawer install. Store preview scripts target the WR package on an emulator.

- `EtaConversationArchive` and `EtaDraftStorage` create an account-bound draft
  before saving the visible conversation prefix. Editing never queues a request.
- `EtaTaskSwitch` checks the live task instance, account and scope before
  revealing a prompt. Recheck temporary permissions before switching sessions.
- `App.etaDraftDisplay` lazily shares one renderer for the workshop and chat
  previews. The verification timeout starts after acquiring the rendering lock.
  Test cancellation and reuse alongside background thumbnail eviction.
- `FrameRates` keeps bounded frame statistics by display rate. Test changing
  rates and clock jumps, persistence and the Eta privacy filter when exporting.

## WR.76 checks and recovery

- The Dutch resources, voice strings and stock OWL examples come from upstream.
  WR keeps its own package, updater, signing key and distribution assets.
- `EtaRoutesStorage` keeps role choices, optional input prices and an OWL
  image preference in private storage per owner. Only planning and testing
  can use a cheaper assigned model. This requires explicit prices in the same
  currency, an opt-in and confirmation of recipients on the team sheet.
- `EtaTeamJournal` keeps a checkpoint for the last team turn in a chat.
  Match owner, request, prompt and selected text files before manual retry.
  Never replay the leader, tools or successful helpers on reopening a chat.
  An idle warning after two minutes is informational. A network change
  alone does not establish that the provider resumed sending content.
- `EtaTaskFileChanges` distinguishes a reported path from a saved version.
  Require the same account, request, revision, current content and permissions
  before restoring. Branches contain visible conversation text only.
- `EtaWorkshopSession` saves unsent text per project. `EtaWorkshopVerifier`
  checks previews at three sizes with sample data. The ordinary `owl_write`
  receipt reports isolated runtime checks separately from actual rendering.
- Run `./gradlew -PetaUiTests=true :app:testFossDebugUnitTest --tests '*EtaComposeUiTest'`
  separately after the regular tests. It uses Robolectric API 37 and native
  graphics. Check device rendering, rotation and service recovery on Android too.

## WR.75 execution boundaries

- `EtaChatModel` is the only entry for a team turn. `EtaTeamSheet` captures
  explicit recipients. `EtaTeamRunner` rechecks them before dispatch.
  Only selected ordinary text files can cross that boundary. Keep history,
  screen frames, terminal captures, grants, skills and project memory out
  of the helper payload. Helpers see the current request and quoted excerpt.
  `EtaTeam` validates role names, bounds notes, uses a spare scheduler slot
  and releases it before waiting to resume. Test one-slot fallback, a changed
  profile, cancellation, pause during fan-out and a missing reviewer.
- `EtaTurnNotes` and `EtaSkills` keep reference material separate from the
  user transcript. Apply one bounded, locally reviewed procedure on fresh
  sends. Skills use the same private file protection and identity as personal
  memory. They are local and outside the previous backup format.
- `AgentFollowThrough` limits extra reviews to progress on an unfinished
  plan or an undispatched stale frame. Never invent completion, retry
  unknown writes or grant privileges from a plan. The provider view can
  replace identical long receipts within a turn by a reference to the full
  result. Preserve all original tool IDs, journal data and transcript rows.
- Test API disconnects before output, partial streams, refusal, cancellation,
  custom LAN endpoints and ambiguous OAuth refreshes. `EtaApiControl`
  releases the scheduler slot during network waits. Revalidate the recipient,
  source permissions and pending restart claim before resuming.
- `EtaAndroidObservation` compares the permitted foreground app before and
  after dispatch. `ScreenCheck` is shared with the Linux console. Keep
  one-time consent, lock state, overlays and uncertain actions fail-closed.
- The task panel combines explicit usage reports while helpers run. At
  completion their totals are folded into telemetry once. Only show a
  context percentage when reported. Never infer one from cumulative usage.

Design references include [Codex skill selection](https://github.com/openai/codex/blob/c97bbfb31ff9580524d3d2f6441fe7e51f94825f/codex-rs/skills/src/selection.rs),
[Claude Code subagents](https://code.claude.com/docs/en/sub-agents),
[OpenCode completion reports](https://github.com/anomalyco/opencode/blob/54841556e655c8f619389a8b44f0e241ee65b845/packages/core/src/session/execution/subagent-report.ts)
and [Hermes task groups](https://github.com/NousResearch/hermes-agent/blob/982b57ed11e39a02143ecfd9fcf13eb1e24f0fc8/agent/subagents/batch.py).
These implementations informed the design. WR uses its own scheduler,
storage and transports.

## Eta work in main

- `EtaChatModel` separates clarifications to a running agent from queued
  messages. Preserve the single-message draft decoder, protected storage,
  account binding, attachment limits and manual recovery of ambiguous
  deliveries. Exercise reorder, process death, reconnection, draft
  restoration and changes of project, profile and permissions.
- `EtaHandoff` prepares editable, local excerpts of visible messages.
  Check the destination before sending and invalidate return links when
  either session is cleared. Never propagate grants between sessions.
- `EtaPeerReview` is an explicit API request for two independent opinions
  on the latest message and its enabled attachments. The scheduler may
  grant one extra reader slot. Both helpers have empty tool lists. The
  main agent receives untrusted notes and retains its own access policy.
  Verify cancellation, recipient changes and usage totals. Keep ordinary
  requests, deferred retries and resumes free of extra review calls.
- `EtaProjectReviewSheet` opens existing project and workspace controls.
  `EtaProjectFiles` handles small, regular text files in the Arch project
  for `arch_write_file`. Verify paths, file identity, expected content
  and project context before any restore. Test symlinks, external changes,
  failed writes and stale OWL evidence after updating the runtime.
- `EtaTileService` enters the chat after keyguard dismissal. Keep the
  service bound to SystemUI through BIND_QUICK_SETTINGS_TILE. Test the
  Android back gesture with modal panels, cancellation and repeated drags.
- `diagnostics/ProblemCapture` stores a bounded, opt-in capture separately
  from normal logs. Test expiry, process restart, frame sampling, deletion
  and ZIP selection with regular logging both on and off.

## WR.74 · Eta Studio

- Upstream [ea2a230b](https://github.com/SimonSchubert/omalauncher/commit/ea2a230b9f8c6feafee93244ce54b59a221d7e1a)
  gives OWL popups their own long presses. Preserve `LocalPanelMenuAction`
  and the optional `LocalTextInspection` hook when merging Render.kt.
  Only the workshop installs a measurement observer. Keep the Romanian
  launcher and WR resources in sync.
- `EtaWorkshopRunner` sends both API and console drafts through
  `etaTestWorkshopReply`. The two-attempt limit covers compiler and runtime
  errors together. `EtaWorkshopProbe` uses the real OWL evaluator with a
  bounded local Host. Treat unsupported samples and timeouts as inconclusive.
  The interactive lab measures actual label bounds separately. Exercise
  scrolling, clipped text, frame updates, large fonts and multiple grid sizes.
- `EtaWorkshopComparePreview` renders both revisions in place with isolated draft
  instances. Fixed snapshots suppress timers, frame clocks and popup windows.
  Check the preview and version history with no permissions,
  no file writes and no retained subscriptions. Test recovery of an interrupted
  request with missing images, a changed account and a newer draft.
- Project storage v2 keeps local usage and the original source for personal
  imports. Old projects get no such metadata. Do not copy usage, the installed
  target, credentials or grants through backup or remix. Preserve the digest
  of the source actually compiled by WidgetEngine. Recheck ownership, layout,
  file identity and persisted data before any write. Test rollback after an
  external edit and keep the original version accessible through history rotation.

## WR.73 · OWL Workshop

- Keep creation, local editing and model-assisted revisions behind
  `EtaWorkshopFiles.check`. The app and game projects use OWL apps. A widget
  project needs the widget declaration and a safe home layout. Every path
  uses the bundled OWL compiler and the existing capability checks.
- `EtaWorkshopSession` owns the work across UI tabs. Workshop models get
  no execution tools. Recheck the selected profile on follow-ups and preserve
  the dialogue boundary when changing accounts or trimming the timeline.
  The user publishes the reviewed source hash. Keep the
  second check of the target and persisted declarations at the write boundary.
- Only a preview instance gets `WidgetInstance.Preview`. Verify that leaving
  the lab releases subscriptions and that test values never reach a published
  instance. Gallery thumbnails are disposable encrypted cache entries.
- `EtaWorkshopPlacement` uses the normal OML layout, page identities and
  staged widget loading. Test full and face pages, manual user resizing,
  concurrent layout changes and rollback after a failed placement.
- `EtaBackupWorkshop` transfers sanitized projects and validated linked
  pictures inside the existing authenticated Eta stream. Re-encrypt media
  on the receiving device. Keep live grants, model bindings, publication
  rights and pending operations out of the restore. Check old archives,
  duplicate IDs, missing assets and combined Home and Eta restores.

## WR.72.2 · Eta integrations

- Keep the set of schemas in `EtaToolCatalog` local to a run. Recheck
  permissions in `LauncherEtaTools` at execution. Test a request to
  load one group, an unoffered operation in the same batch, resumed
  work and a subsequent chat. Cached input is a subset of input tokens.
- `EtaRecall` selects an explicit excerpt with a matching owner and
  revision. Test revocation, changed files, a second account, and a
  cancelled selection. Never forward a search result list to the model.
- Branches have their own history and grants. Recheck the source revision
  and discard pending operations. Keep evidenced sources distinct from
  links in generated text. Check the browser fallback without WebView
  multiple profiles and discard its temporary profile when closed.
- Check blocking and optional Codex questions separately and negotiate
  client message IDs. Do not retry an uncertain submission. Verify
  Arch command interruption, stale input digests, group undo and partial
  rollback after external changes. Keep the system keyboard unchanged.

## WR.72 · Session identity, continuity and diagnostics

- A console draft without an explicit account binding stays local across
  the first save. Preserve the owner check in the scheduler. Test with a
  configured API profile, a fresh Codex chat and all five access modes.
- `EtaApiControl`, `AgentLoop` and `EtaToolLoopGuard` share a turn's action
  receipts. Keep replay markers local to the archive. `EtaCompletionProof`
  compares recent file writes with read-back evidence and records counts.
  Check ambiguous attempts, changed outputs and newer writes to one path.
- `EtaDeferredRetry` holds one claim against a saved text request. Consume
  it before dispatch. Check the user setting, account, desktop, foreground
  and keyguard again after queueing. Verify cancellation, stale revisions,
  changing accounts and app restarts during backoff.
- `diagnostics/` owns the bounded launcher event buffer, optional private
  history, lifecycle listeners and temporary exports. Integrations pass
  only enums, timings and counts. Keep frame listeners off when recording
  is disabled. `EtaDiagnosticsSheet` also opens from OML settings. Check
  the launcher-only export, old journal decoding, ZIP preview equivalence,
  clearing during a crash, and offline startup with no account configured.
  The system exit report is optional. Never add contents of logcat,
  throwable messages, typed text, account IDs or command arguments.
  A fatal JVM crash can leave up to eight numeric locations. Match
  `method_id` against Java's String.hashCode of the runtime binary class
  name, a hash sign and the method name in that exact APK. Use the
  reported line and surrounding frames to disambiguate collisions. A
  method ID alone does not establish the root cause. When using R8
  retrace, verify the mapping ID against the exact APK. A rebuild from
  the same Git commit can produce a different mapping.

## WR.71 · In-flight Eta controls

`EtaChatModel` owns one `EtaApiControl` for each native tool-capable turn.
The full chat, home sheet, task manager and service notification use that
same controller. A pause drains a started tool and releases the scheduler
slot. Resume rejoins the queue. A clarification interrupts the provider
request and discards unstarted commands. Preserve each call ID, its receipt
and the user correction together when editing the transcript or its budget.
Codex CLI keeps its native steering channel. Editing a pending plan uses
the same correction path and never grants access to a tool.

Manual control expires Android frames across sessions. A fresh read on
return requires a prior authorized text read, the same remembered app,
installation and account, and the normal live permission checks. Its UI
text travels as a tool result for one request. A changed screen is only an
observation. Arch file writes compare a read-back digest with the requested
bytes. Keep usage counters optional and separate from model history.

The OML panel opens the existing task. The chat activity reuses its
session, model, draft and attachments. Both surfaces use `EtaModelChip`,
`EtaModeChip` and `EtaChatAttachments`. Keep the account confirmation
inside the full model picker when ownership of legacy data is unclear.
`EtaSettingsScreen` groups execution, providers, appearance, launcher
shortcuts, tools, per-account permissions and diagnostics. Both permission
entry points use `EtaPrivacySettings`.

The opt-in unlimited setting lives in `eta-work-queue` alongside the
independent parallel task count. `EtaContinuity` reads its current state
during a turn. Retry only a provider call, with backoff and an offline
network callback. Free the API slot while waiting. Stop waiting on
cancellation or opt-out. Continue a length-limited text answer with its
saved prefix. Refusals, unusable responses and ambiguous tool outcomes
still stop. Codex CLI can reconnect before dispatch. In unlimited mode,
`EtaCodexReconnect` can also continue once after the CLI exhausts its own
stream retries. Keep the same process, lock, thread, settings and grant.
Wait up to two minutes for Android to validate the network, then check
the failed turn against both live events and full history. A partial reply,
a tool, steering, a changed workspace or inconclusive evidence stops
automatic continuation. Only send a short continuation with a fresh
client ID. `EtaRestart` v3 links its receipt to the original message for
read-only recovery. A process restart never authorizes replay.

`EtaNetworkTrace` samples Codex connection events without background
polling. The diagnostic export retains up to 24 samples per run, with
relative times, transport class, connectivity flags, HTTP status and
allowlisted error categories. Never store raw error text or network IDs.
Test `EtaCodexReconnectRuntimeTest`, `EtaRestartTest`, `EtaDiagnosticsTest`
and `EtaNetworkSummaryTest` when changing the CLI protocol.

Run `EtaControlTest`, `EtaInterruptionTest`, `EtaContinuityTest`,
`EtaContinuationProtocolTest`, `EtaWorkTest`, `EtaTaskSchedulerTest`,
`EtaChatLayoutTest`, `EtaPanelComposerTest` and `EtaArchToolsTest`
when changing these paths. Test lock, revocation and foreground app
changes before enabling a new handoff source.

## WR.70 · Omalauncher 2.1.0

The second parent is [upstream v2.1.0](https://github.com/SimonSchubert/omalauncher/commit/8ea08ac9cdf2daf337e6a45879bcb9db20f8bf55).
Keep `PackagesScreen` aligned with upstream. After importing a Linux app list,
check that missing apps appear immediately, search hides the card and the list
retains a manual scroll position. Check WR.69 upgrades using `WrFeedTest`.

## WR.69 · Portable Eta records

The second parent is [upstream 584ece8f](https://github.com/SimonSchubert/omalauncher/commit/584ece8f3f3be120d7cc822cb1ac073391197140).
Keep upstream launcher export, widget merge and package reconciliation.
The WR extension adds two explicit selections in `ui/settings/BackupScreen`.
`backup/EtaBackupStream` wraps a fresh file key with upstream `BackupKeys`.
Each bounded record authenticates its sequence and the API-key selection.
An authenticated final record is mandatory. Home and other normal sections
remain readable, as in upstream.

`eta/EtaBackup` exports logical chats and allowlisted memory and command files.
`EtaPortableModels` keeps model bindings pending until the same account and
endpoint reconnect. Exclude OAuth tokens, CLI thread handles, live run state,
recovery queues, approvals, Android and root grants. Never copy the device
keystore. Re-seal records under the destination key before `BackupSwap`
commits the import. The startup swap overlays individual staged files, checks
for concurrent edits and shares rollback with the launcher.

For each upstream merge, run the backup and archive tests. Check a fresh
installation with a different Keystore, a wrong password, a truncated archive,
existing local data, same-model accounts and a pre-WR.69 upgrade.

## WR.68 · Omalauncher 2.0.0

The second parent is [upstream v2.0.0](https://github.com/SimonSchubert/omalauncher/commit/ed183f764f7f7383aed51a9f18032f58ed489950).
Keep the WR application ID, update feed and increasing WR code across
upstream version changes. Use `WrFeedTest` to check upgrades from WR.67.2.

- Keep generated Arch guides conditional on `BuildLimits.usesScreen`.
  Preserve the seeded-file policy and WR consent rules in the short guide.
- Both `ScreenCommands.act` and `EtaAndroidScreen` wait for the user to
  release the voice bubble before their last target checks. Check app
  changes, revoked access, locking and stale frames during a drag.
- `ScreenAccess` temporarily passes gestures through the orb. Restore
  touchability on the main thread on cancellation as well as success.
  Keep the permission card secure and preserve window-only screenshots
  for remembered Eta grants.

## WR.67 series screen boundary

The second Git parent of WR.67 is upstream `2882029e`. Preserve the FOSS-only
`ScreenAgent` service, its Android binding permission and the Play
manifest check. Linux and native Eta calls share the lock in
`linux/ScreenCommands` and the existing Android `ScreenControl` instance.
A native screen call never needs a shell, a guest file or root.

- `eta/LauncherEtaTools` exposes the tools only in general API chats on
  builds declaring the service. Check the active account, model, workspace
  and `EtaPrivacyPolicy` both before and after the user prompt.
- `eta/EtaAndroidScreen` owns one request's short-lived frame identifier,
  service reference and UI digest. A new task or action invalidates it.
  `EtaToolLoopGuard` records Android actions as mutations.
- `system/ScreenApps` and `ScreenAgent` present the request over the target.
  `eta/EtaDeviceAccess` stores native grants by recipient and app install.
  A remembered image grant uses only Android 14+ window capture. Never
  fall back to a silent full-display capture. Recheck the grant revision,
  foreground package, device lock and account policy before dispatch.
  API and console root grants are independent of each other, remembered
  apps and explicit chat grants. Keep them out of backups. Test the default,
  revocation and chat overrides in `EtaDeviceAccessTest`.
  Never reuse guest grants for Eta.
  Guest screen reads, screenshots, waits, app opening and navigation also
  need a one-time decision. Other guest interactions use upstream grants.
- Keep the stock launch path independent. Recheck denial, cancellation,
  screen lock, changing foreground apps, revoked tools, stale node IDs,
  protected dialogs, reconnection, replay and Play without the service.
  Run `EtaAndroidScreenTest`, `ScreenCommandsTest`, and the account and
  recovery suites. Confirm real Android dispatch with a disposable app
  and a test account before publishing.

## Ownership

Paths below are relative to `app/src/main/kotlin/dev/omalauncher` unless noted.

| Area | Source of truth | Integration |
| --- | --- | --- |
| Home, drawer, page editor, gestures, app launches | Upstream `ui/home`, `apps`, `Runtime` | WR adds the home-page preference, optional chat entry points, app lookup for Eta and dispatch of local command shortcuts. |
| Layout, files, OWL, themes, wallpaper | Upstream `widgets`, `theme`, `owl/` and assets | Page identities and selection, command pins, visible widget selection and access for Eta's plan executor. OWL compiles and runs under its own permissions. |
| Linux, terminal, keyboard, windows | Upstream proot, `wayland`, `LinuxWindowActivity`, `ui/terminal`, `ui/WindowManager` | Eta observes open sessions, runs authorized Arch commands and opens apps through the launcher. Each graphical Linux window remains a regular Android task. |
| Agent | WR `eta/`, `ui/home/Eta*`, `EtaDeskState.kt` | One session pool for full chat, the home sheet, history and tasks. No provider request on a search or preview alone. |
| Delivery | WR Gradle application ID, release rules, signing workflows and update feed policy | FOSS ARM64, `dev.omalauncher.oml`, permanent signing certificate. Upstream Play and F-Droid releases belong to a different package. |

## Boundaries

- `MainActivity`, `Home`, `LauncherState`, `PromptBar`, the menu, rail and
  settings delegate to the Eta surfaces. Under **Workspace**, switch off
  bar, hold, search, floating button, edge and command line to keep the
  ordinary launcher controls. Settings can reopen Eta. Hiding entry points
  does not erase chats, revoke grants or stop an active task.
- `EtaChatModel`, `EtaSessionPool`, `EtaTaskScheduler`, `EtaRunService`
  and `EtaTurnRecovery` manage account-scoped chat and work. Preserve
  auth and history formats, operation IDs, result pages, confirmation
  state and interrupted turns. Never infer success or replay a write
  from an unconfirmed outcome.
- `LauncherEtaTools` routes Android app lookup and opening, Arch packages,
  apps, file operations and commands, launcher and OWL access, home capture
  and workspace operations. `EtaWorkspaceWire` defines the action schema.
  `EtaDeskState` describes pages and the running Linux apps.
  `EtaDeskPlanner` validates grid cells, page types, app IDs and OWL
  constraints. `EtaDesk` and `EtaWorkspaceController` handle preview,
  confirmation, revision checks, serialized changes and conditional undo.
  Keep local plans and remote tool calls on the same validation path.
- `EtaPrivacyWindows` rechecks the visible OWL source or the chosen live
  terminal before attaching content. The user can inspect the attachment.
  Preserve separate context and tool permissions. External text never grants
  permission. The FOSS-only `linux/EtaRoot.kt` and `cpp/eta_chroot.c` support
  explicitly authorized agent sessions. Keep the signature permission and
  caller checks on `EtaArchLinkService`. The chat and foreground run service
  stay private.

## Eta command execution

- `EtaExecutor` owns the process start paths for the console protocols and
  `EtaArchTools`. Standard Arch calls remain in PRoot. Only an authorized
  `android_root_run` uses the KernelSU chroot from an API conversation.
  The command gets null stdin while the launcher retains the native
  supervisor pipe until exit. A failed root start never retries in PRoot.
- `EtaDeviceAccess` stores a local set of hashed account and endpoint
  identities separately from CLI defaults. Each API request snapshots its
  revocable permit. `LauncherEtaTools` rechecks permission, profile and
  project at dispatch. The FOSS backend checks authorization again before
  sending its start signal. Do not expose this tool to OWL, screen design
  sessions, unapproved accounts or Play builds.
- On upgrades test `EtaExecutorTest`, `EtaRootTest`, `EtaToolReceiptTest`
  and `EtaDeviceAccessTest`. Verify cancellation during startup and active
  commands, the disabled path without Linux, account switching and
  recovery with uncertain outcomes. On an authorized ARM64 device check
  the UID through KernelSU and revoke access during a long operation.

## Layout upgrades

`widgets/HomeMigration.kt` reads previous page records from the v2 cache
and TOML. `HomeStore` preserves the old bytes in the app's private
`noBackupFilesDir/wr65-layout/` using a content hash before replacing
legacy layouts. If archiving fails, leave the original file alone and retry
after fixing storage and restarting. The archive is local and is lost on
uninstall or clearing the app. It is not a full device backup.

The v3 cache and TOML store page IDs independently of content. Keep ordinary
icons, files, faces, empty pages and page-scoped memory. Select an ordinary
home page when the previous one was experimental. With no ordinary page,
provide a standard OML grid. Old window recipes stay in the local archive.
Do not start old guests, execute saved commands or reissue privileged work
during conversion. Obsolete preferences can remain inert in private storage.

## WR.66.1 integration checks

Use the [source comparison](docs/WR661.md) and [warning inventory](docs/WR661-WARNINGS.md)
when revisiting these changes. The upstream revision is unchanged. The
OWL compiler sources, protocol level, built-in widgets, compositor and
terminal are upstream code. The CLI source set uses the Gradle create API.

- The launcher's foreground screen count arms and cancels a delayed FOSS
  metadata check. The settings route exposes the existing flavor interface.
  Play keeps its own updater. The WR FOSS feed lives in `WrFeed.kt`. Use a
  `WrTransport` fixture in tests, never a configurable release URL. Only use
  signed WR tags, matching uploaded ARM64 assets and their SHA-256 digests.
- The release certificate in `WrPackage.kt` must match
  `.github/ci/oml-release-cert.sha256`. Check the cache file again before
  handing its private read URI to Android. Only FOSS declares
  `REQUEST_INSTALL_PACKAGES`. No silent installs, periodic worker or new
  service. Exercise both channels, cancellation, stale versions, wrong
  signers and a changed file before shipping.
- Keep the page IDs, cache validity check and guard against invalid page
  lists together. All observers of a widget directory share one OS watch.
  Compare profile access, shortcut selection and reloading an updated app
  with an unmodified OML build.
- The session pool owns Eta's lazy stores and tools. Keep history scoped
  to the account, group contiguous activity rows without repeatedly copying
  the prefix and test background recovery without repeating an operation.

## Next upstream sync

1. Confirm the latest WR tag, save its commit and check the merge base with
   `https://github.com/SimonSchubert/omalauncher`. Inspect the upstream
   range, including changes to OWL levels, file versions, permissions and
   Android SDK requirements. Compare with `git diff <upstream> HEAD -- app owl`.
2. Work from WR main. Merge the reviewed upstream commit with
   `git merge --no-ff --no-commit <upstream>`. Keep both parents. Review
   auto-merges at the boundaries above. Preserve WR package, signing,
   backup exclusions, credentials, update policy, foreground service,
   Arch link, FOSS helper, translations and shrinking rules.
3. Check upstream pages with all Eta entry switches off. Check home selection,
   app search, icons, folder placement, OWL widgets and apps, Linux terminal
   and Wayland. Upgrade from both WR.65 builds with mixed and legacy-only
   layouts and a populated Eta profile. Restart and check the archive, page
   memory, preview, stale-plan rejection, undo, background work and crash
   recovery. Exercise tools and account isolation without privileged access.
4. Run `:owl:test :app:testFossDebugUnitTest :app:checkPlayDebugPermissions`,
   both debug lints, `scripts/sanitize-c.sh` and emulator checks. Review the
   merged manifest, resources and optimized ARM64 release. Android's own
   virtual displays in wallpaper and preview code are upstream features.
   No guest display broker or launcher transition protocol is required.
5. Increase the WR version code. Use the existing signed Actions workflow.
   Compare the certificate against both the preceding APK and
   `.github/ci/oml-release-cert.sha256`. Check the package, ABI, permissions,
   embedded commit evidence and SHA-256. Verify the public download again.
