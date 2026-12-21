# Omalauncher WR · OML + Eta

The development branch tracks [Omalauncher](https://github.com/SimonSchubert/omalauncher) 2.1.0 through [`7ae5f554`](https://github.com/SimonSchubert/omalauncher/commit/7ae5f554eefcd2339e643f8dbbdd9bc03f0ed3f3). [WR builds](https://github.com/mishaqp/omalauncherWR/releases) use a separate package and signing key. The Play link and original gallery below show upstream. [See WR on Android 17](docs/WR66.md).

**WR.79.1** adds a search bar editor in **Settings → Appearance → Search bar**.
Customize the shape, typography, colors, opacity and motion. Import a photo or
icon, choose the actions for a tap and a long press, then review and apply the
result. Save up to 20 styles, follow the current theme and OWL panel again, or
disable the entire bar without losing a design.

You can also ask Eta to edit a design. The draft uses placeholders for your
images and apps. Choose local items in the proposal before applying it.
[Release notes](CHANGELOG.md#210-oml791-versioncode-222)

An Android home screen with the look of [Omarchy](https://omarchy.org), and an
optional Arch Linux ARM system next to your phone apps. Omalauncher runs the
system under proot, without root, and is its Wayland compositor: every Linux
window opens as its own Android task, with its own card in Recents.

<a href="https://play.google.com/store/apps/details?id=dev.omalauncher"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="80"></a>

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01.png" width="24%" alt="The manga face">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02.png" width="24%" alt="Arch Linux widgets and a terminal tile in Aetheria">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03.png" width="24%" alt="A rocket-launch home screen in Redshift">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04.png" width="24%" alt="Coding agent widgets in Tokyo Night">
</p>

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/05.png" width="24%" alt="Vantablack">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/06.png" width="24%" alt="Voice: talk to your coding agent">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/07.png" width="24%" alt="The terminal">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/08.png" width="24%" alt="The widget store">
</p>

- **Themes**: all 23 Omarchy themes, with their wallpapers, applied to the
  launcher and to the Linux apps, plus the community themes from
  [omarchy.org/themes](https://omarchy.org/themes/), or your own in
  `~/.config/omarchy/themes`
- **Widgets** written in OWL, a small declarative language you can edit on the
  phone, plus a [widget store](https://github.com/SimonSchubert/omarchy-widgets)
- **Linux, optional**: pacman and the AUR, Linux apps in their own windows,
  terminal widgets, a file manager, and opt-in GPU acceleration on Mali and Adreno 6xx+ GPUs
- **Coding agents**: the bar at the bottom sends a prompt to Claude Code, Codex,
  Copilot, opencode and others, which open in a terminal
- No account, no ads, no tracking

Needs an arm64 phone with Android 10 or newer. Without Linux, the launcher still
has the themes, wallpapers, Android apps and the widgets that don't run commands.

## Using it

The bar: the one input at the bottom of the home screen opens apps and asks
coding agents. Focusing it opens the list of Linux and Android apps; typing
narrows the list, and Enter opens the highlighted app. Choose the visible
agent action to send a request. Tab and the arrow keys move the highlight. Tap the agent's name to pick another
installed one; the choice is saved in `~/.config/omalauncher/agent`. Hold the mic to talk and release to send, or tap it to dictate
into the field. Speech is recognized by Android (on the device when the phone
supports it), so only text reaches Linux.

The app drawer is a widget too, `drawer.owl` in the widgets folder, so an
agent can rewrite it. Here Grok sorts it into folders:

<img src="art/drawer-folders.webp" width="360" alt="Grok rewrites drawer.owl, and the app drawer opens sorted into folders">

### Backup

Open **Settings → Backup** and choose what to export. Turn on **Eta**
for chats, pinned titles, page and project memory, commands and models.
Choose **Eta API keys** separately if you want to move API credentials.
Choose a file and a strong password. Keep the password somewhere safe.
Only the Eta section and optional widget secrets are encrypted.

To restore, finish active tasks, import the file and enter the password.
The launcher restarts. Local chats, notes and commands win on matching IDs.
Reconnect the same account to use its models and memory if keys were omitted.
Sign in to Codex again on a new device. Sessions, permissions, running jobs,
drafts, attachments, project files and Linux files stay on the original device.
Include **Home** to carry the page IDs used by page memory. Other launcher
sections can replace local settings. Import only files you trust and make a
fresh export first. The Linux app list helps reinstall packages under
**Settings → Packages**. Missing apps appear at the top when you open the list.

### Eta on standard OML pages

Arch agents now see the commands and phone features available in their
build at the beginning of their guides. The floating voice bubble stays
visible during screen capture. You can drag it while an agent works.
Agent gestures wait for release and the launcher checks the target again.
A tap under the bubble reaches the app. Existing Eta permissions still apply.

Open **Eta** from the launcher bar. Choose **Settings → Launcher shortcuts**
to arrange its entry points. **Ask Eta** copies an app or a search into
a draft. The bottom sheet and full chat share a conversation, attachments
and task. Tap the model at the top to switch profiles. In a new chat,
tap **How can I help?** to hide or show the quick actions. Use its settings
icon to reorder or hide individual shortcuts. The empty chat can reopen
recent work and up to four favorite commands for the selected account.
Long-press and drag the running task capsule to choose a free spot.
Portrait and landscape remember separate positions.

**Settings → Task execution → Unlimited** is off by default. Turn it on
to continue length-limited API text replies and retry temporary connection
failures with a growing delay. The choice persists until you turn it off.
Retries can cost extra tokens. Permissions, provider quotas and parallel
task limits remain in force. Ambiguous changes still require verification.

**Resume after restart** is a separate opt-in under **Unlimited**. If a
provider rejected a plain text request before any tool or reply, reopening
that chat can start a countdown. Tap **Cancel** to keep it paused. The
request must still match the account and workspace. The phone must be
unlocked. This option excludes CLI, attachments and root sessions.

During a native API task, pause, send a clarification or edit the remaining
plan when available. Eta finishes a tool that already started and skips
superseded actions. **I'll take over** appears when Android screen control
is available. Resume on an unlocked phone. Codex CLI keeps its native
clarification support. Other terminal agents use their own controls.

- Long-press a chat to pin, rename or delete it. In the history menu,
  choose compact rows or hide message previews. Conversation titles are
  shortened on the device. Renaming a chat never sends a request.
- Open **Tasks** from the chat menu to see active work and history.
  The settings button changes how many tasks can run at once.
- Expand a step to inspect the available command, result and elapsed time.
  Copy a reply or reopen an eligible text request as a draft. In OWL
  file history, compare saved versions before restoring a change.

Choose a page and preview a **Battery widget** or an **OWL counter app**.
**Development desktop** creates a grid page with a Linux terminal,
a browser that loads its HTTPS address on tap and a memory monitor.
The terminal needs Linux. Review the changes, apply or cancel.
If the page has changed, prepare a new preview. **Restore layout** undoes
the last eligible change in this session. Close an active terminal before
undoing its placement.

**Run locally** accepts `battery`, `development`, `owl app`, `oml` and
structured actions. You can try `[{"op":"create","kind":"oml"}]` offline.
Page zero in a follow-up action selects the page just created in that plan.

- **Tasks** starts with two concurrent requests. Choose one to four or
  **Unlimited** for memory-based scheduling. Writes share a lock. Android
  can stop background work. Reopen interrupted tasks and check the last
  action before continuing. Opening a task never submits it again.
- **Memory and commands** stores private notes by account, desktop and
  project. Review older WR.64 project notes before saving them under
  an account. Clear a note and save to remove it. Save a local plan or
  a prompt, mark it as a favorite or add a shortcut to an OML page.
- **Access and privacy** controls native Eta tools and context sources.
  A selected OWL widget capture or terminal excerpt goes through review before
  attachment. Inspect it for private content before sending. External CLI
  agents keep their own access rules.

### Android apps in Eta

On the GitHub FOSS build, open **Settings → Permissions → Screen lock and
agents** and review the new Android accessibility service. Enabling this
service is optional. It replaces the former lock-only service. If you used
double-tap lock, review the new permissions before enabling it again.

In a general Eta chat with a tool-capable API model, try “Open Notes and
type Hello into a new draft. Leave it unsent.” Keep the phone unlocked.
Eta can open an app using the normal launcher. Check the package and
model in the request and choose **Allow once** or **Always for this app**.
The second choice allows the current Eta account to read, type and interact
in that app across requests and chats. On Android 14 and later this includes
images of that app window. Notifications and other apps may appear in a
full display screenshot, which still needs separate approval. Global home,
overview and system panel commands also need separate approval.

Open **Access and privacy → Trusted apps** and tap the package to revoke it.
Reinstalling the target, changing its signing identity or turning the service
off invalidates access. If the launcher cannot determine the installation
or distinguish two copies in different profiles, only one-time access is
offered. Data already shared can remain in the chat and at the provider.

**Access and privacy → Full Root** is optional on FOSS ARM64. Start
Arch, grant OML access in KernelSU, open a general chat with the desired
API profile or console agent and tap its entry. Eta checks KernelSU and
Arch on the device. Successful grants persist across chats and restarts.

- **API**. This applies to every tool-capable model on the chosen account
  and endpoint. Ordinary Arch tools can run without further prompts.
  For Android administration Eta can explicitly call `android_root_run`
  through the same privileged Arch environment as console agents.
  Try “Use android_root_run to run id -u and show the result.”
  Switching keys, accounts or API servers requires a new grant.
- **CLI**. The chosen agent inherits root in general chats with default
  permissions. Explicit chat overrides are preserved.
- **Risk**. The model can change system settings, delete data and send
  command output to the provider. Treat a root-enabled account like an
  administrator of your device. Screen grants remain separate. Use the same
  settings to revoke access and cancel affected tasks. This does not undo
  completed changes or revoke OML access in KernelSU.

- **Access and privacy → Custom** controls screen reading, screenshots
  and actions separately per Eta account. A fresh observation is needed
  before each tap, scroll, edit or navigation command.
- Linux agents use the separate `omalauncher screen` interface described
  below. Their per-app grants do not authorize native Eta requests.
- Disable the service in Android Accessibility to turn off both paths,
  the floating voice bubble over other apps and the accessibility lock
  gesture. Ordinary app launching, OML, OWL and chat still work.

### On main · Eta changes since WR.71

- Add **Eta** from the Android Quick Settings tile editor to reopen a task
  or a chat. Android asks you to unlock the phone first.
- While Eta works, send a clarification to the current task or queue a
  separate follow-up. Edit, move or remove pending messages. The queue
  holds up to 16 messages within a combined 2 MiB limit. Check interrupted
  requests before continuing.
- Review your project folder, file changes and OWL output from the chat
  menu. File history covers OWL and eligible small text files saved with
  `arch_write_file`. Shell commands have no general undo. Inspect the
  diff before restoring an eligible file. If someone
  edited it again, Eta refuses to overwrite the newer copy.
- Check the recipient and edit a handoff before sending it. Bring a
  reply back as a draft while the original session is still open.
- In an API chat, write a draft and choose **Two assistants** from the
  chat menu. Confirm only if the selected model can receive the current
  message and attachments twice more. These requests cost tokens.
  The helpers share no additional history or tools. They run in sequence
  if no second slot is available. The main agent checks their suggestions
  and produces one reply.

### WR.75.1 · Recovery and data safety

- Resuming a saved task leaves a separate message or quote and its files
  in the composer. Files you attach to an empty composer or a continuation
  request can still accompany the resumed task.
- Stopping a reconnect before dispatch leaves the message in the queue
  for manual sending. Check the recovery panel for unresolved CLI actions.
- If an edited home layout lists only unavailable apps, the previous
  shortcuts stay in place. Correct the entries in `layout.toml` or use
  `tiles = []` for an intentionally empty page.

### WR.75 · Eta Autonomy

- Type a new task, open **⋮ → Agent team**, choose the models and confirm.
  A planner picks useful roles. Development and testing can run side by
  side when the scheduler has space. Review sees their proposals. The
  main agent alone uses the chat's tools and verifies the result. Helpers
  have no shell or device privileges. Each selected model receives your
  message and quote. Sharing eligible text attachments is optional.
  A team can cost up to four additional model calls. Ordinary sends stay solo.
- Open the current task for progress, specialist reports, individual stops,
  the plan, tool results and available token counts. A test proposal does
  not establish that a test ran. Inspect the actual tool output. File
  changes show line numbers and expandable context for saved comparisons.
- **⋮ → Skills** stores reviewed steps locally per identity. Choose a skill
  or start a fresh message with `[eta:name]` or a configured opening phrase.
  Inspect the selected steps in the request preview. Chat actions can turn
  the last answer into an editable draft. Remove sensitive details before
  saving. Skills confer no permissions and are not executable plugins.
- In Unlimited mode an API turn waits for connectivity and reviews unfinished
  plans after progress. A stale Android frame can prompt a fresh read.
  Stop cancels the wait. Custom endpoints can still run on a local network.
  Review uncertain operations manually after a process interruption.
- Android screen tools support `find` on reads and `expect` on actions.
  With saved access Eta checks the same app after dispatch. For one-time
  grants a new read needs permission. The terminal has an equivalent
  read-only `omalauncher screen check` command with separate consent.

### WR.74 · Eta Studio

Open **Eta → OWL Workshop** and choose a widget, program or game.

- **From an image** attaches a reference and prepares a request. Review the
  draft and select an image-capable model before sending. You can also start
  from an offline example or edit a compatible personal home widget. Only a
  confirmed update in **Preview** changes the installed widget.
- **OWL checks** runs the compiled logic with local sample inputs in two
  portrait sizes and one landscape size. Eta can use one repair attempt
  per generation for compiler or runtime errors. It keeps the previous
  draft if the repair fails. Inconclusive checks are shown separately.
- **Label check** looks for truncation and possible overlaps in the displayed
  OWL text and buttons. Try the other tile sizes from the same sheet.
  Custom canvas drawings and every possible interaction still need review.
- In **Edit from screenshot**, tap a label to put its source line in the
  draft without attaching pixels, or mark an area and attach the image.
  A suggestion never sends itself.
- In **Code**, toggle the frame icon to interact with the current valid
  code using sample data. In **Versions**, compare renders, inspect the
  source diff and restore a draft. Updates recheck the file and saved fields.
- Project totals use provider-reported tokens. Missing reports stay unknown.
  After an interruption use **Recover request as draft** to review the last
  request and its attachments before sending again.

### WR.73.1 · Codex connection recovery

With **Settings → Task execution → Unlimited** enabled, Eta can wait up
to two minutes for connectivity after Codex CLI exhausts its own retries.
Eta checks the live session and saved turn before asking Codex to continue
once in the same thread. It does not resend the original text or attachments.
If a reply or tool has started, the session changed or the outcome is
unclear, review the paused task before continuing. This extra request
can cost tokens.

Open **Task diagnostics** to check connection changes and errors around
the interruption. The network timeline omits network names and addresses.

### WR.73 · OWL Workshop

Open **Eta → OWL Workshop**. Choose a widget, program or game. Try the
battery, timer or target game offline, start from code, or describe a project
to an Eta model. The gallery filters projects by kind and searches by name.

- In **Eta**, select an API model or a supported CLI. You can configure a
  provider here. The selected model receives the project source and your
  current request. Switching accounts keeps the earlier dialogue local.
  Only attach screenshots you want to send with this request.
- **Preview** runs the current saved draft. Try different widget sizes or
  switch from live to test data. These controls affect only the preview.
  The page picker shows the actual space available on each home page.
- **Code** checks edits on the device. Review the diff before saving a draft.
  **Versions** keeps up to 24 earlier sources. Restoring one leaves the
  installed copy and its saved values alone. Projects keep the latest 256
  workshop messages.
- Use the copy icon to experiment with a separate project. Copies include
  project images and source, with their own ID and no previous conversation
  or saved game state.
- Install from the preview. Widget updates recheck the selected page and
  available cells. Apps and games appear in the menu. Updates that would
  remove a persisted field are blocked.
- In **Settings → Backup**, include OWL Workshop in the encrypted Eta backup
  to transfer projects, conversations, past versions and pictures. Home
  backups separately contain installed widgets and their data. Restoring a
  draft does not grant permission to overwrite an installed file. If you also
  restored the installed copy, use the copy icon to publish under a new ID.

### WR.72.2 · Working with Eta

- In a completed answer, review sources, start a separate conversation
  from that point, or edit selected excerpts before saving project notes.
  A conversation branch leaves the project files where they are.
- Choose **Recall from chats** to add one previous message as a quote.
  A provider can request an excerpt, but only the excerpt you select and
  confirm is shared. The picker searches the current archive and account.
- Codex can ask questions while a task is running. On supported versions
  the client can also check an interrupted submission by its message ID.
  Check the result of unfinished actions before attempting them again.
- In the project panel, inspect a task and choose the eligible files to
  restore together. When a file has changed, review the conflict first.
  Arch command cards also show the amount of output and bounded excerpts.
- Open a web page from the chat menu. The isolated reader supports public
  HTTPS pages with no scripts on Android 11 or newer when WebView supports
  separate profiles. Use the external browser on Android 10, for sign-in and
  interactive sites. To share text, copy the passage, paste it into the
  preview and review the draft.
- In **Memory and commands**, save reusable prompts with fields. The crash
  template puts the selected app and a limited excerpt from the current
  launcher log in a draft. The log describes OML and can include events
  unrelated to the selected app.
- API chats can load groups of tools as needed. Check task diagnostics for
  input, output and cached input when the provider reports those counts.

### Diagnostics

Open launcher **Settings → OML diagnostics**. The current session keeps
up to 512 events in memory. Enable **Keep OML logs between restarts**
before reproducing a crash or a freeze. This saves up to four earlier
sessions locally and measures slow frames and touch delivery. Turning it
off deletes the OML logs. Android manages its own process exit records.

Use **Why isn’t it working?** beside a chat error to check the selected
agent, account and access. **Record a problem** captures up to five minutes
of OML and Eta events locally. A new capture replaces the previous one.
Regular logging retains its own settings. Select the recording when
exporting if you want to share it.

Select **Include earlier sessions and Android exit reasons** if relevant.
Choose **Include Eta diagnostics** to add the latest task. Enable
**Continuous run logs** before testing several tasks, then select the
saved runs to share up to 64 of them. Stopping this separate Eta journal
leaves its existing entries intact. Use **Task diagnostics** in Eta for
direct access. Refresh the report, review the files and share the ZIP
with a recipient of your choice. There is no automatic upload. Reports
omit message text, commands, file paths, credentials, screen content,
installed app names and touch coordinates.

### Updating WR

To install WR.73.1 manually, download the [signed FOSS ARM64 APK](https://github.com/mishaqp/omalauncherWR/releases/download/oml/signed-v2.1.0-oml.73.1/Omalauncher-OML-2.1.0-oml.73.1-arm64-v8a.apk)
and install it over the previous WR without clearing data.

From WR.66.1 open **Settings → WR updates**. Tap the channel to switch
between stable releases only and stable plus pre-releases. The signed
build checks GitHub when active, including pre-releases by default.
Turn off **Automatic checks** to check manually. A channel change also
checks that channel. Review the release notes, download the APK, then
tap **Install update**. On Android's first prompt, allow WR to install
apps from this source, return and tap **Install update** again. Confirm
in Android. You can revoke this permission after installation.

WR verifies the file against the GitHub asset digest, package name,
release certificate, version, version code and ARM64 libraries. The
updater never downloads an APK in the background without a request.


The first load of a legacy layout keeps a private copy under
`noBackupFilesDir/wr65-layout/`. Standard OML items stay on their pages.
If your home page used the retired desktop, WR selects an ordinary page
or provides a standard page when none exists. Experimental window sessions
are not restored. Review any saved commands that referred to those windows.
Previous source files and screenshots remain available in the
[WR.65.1 archive](https://github.com/mishaqp/omalauncherWR/tree/archive/wr65-hyprland).

See the [integration guide](FORK_ARCHITECTURE.md) for data ownership and
upstream sync checks.

### The `omalauncher` command

Scripts and agents in Linux reach the phone through `omalauncher`:

```sh
omalauncher location          # approximate {lat, lon, accuracy, time}
omalauncher calendar 7        # the events of the next 7 days (14 if not given)
omalauncher battery           # level, charging, temperature, health...
omalauncher environment       # air pressure, altitude, light, temperature, humidity, where the phone has the sensor
omalauncher steps             # the steps walked today
omalauncher airpods anc       # the connected AirPods: read them, or change a mode or setting
omalauncher notify "build done" "all tests passed"
omalauncher share report.pdf  # Android's share sheet, for you to pick an app
omalauncher folders           # the phone folders you let Linux reach
omalauncher ls Camera         # what's in one
omalauncher get Camera/IMG_1.jpg .          # copy from one into Linux
omalauncher put report.pdf Documents        # and back
omalauncher pick              # Android's file picker; what you pick is copied to ~/Downloads
omalauncher devices           # the other phones and Omarchy computers that sync with this one
omalauncher devices sync Laptop theme off   # what syncs with one; also connect, disconnect
omalauncher-sync call widgets # a request to a device this phone follows
omalauncher screen            # what's on the screen; shot, open, tap, scroll, type, notifications, wait… (GitHub/F-Droid build)
omalauncher version           # the launcher's version and the commands it has
```

It prints JSON and only uses what the launcher was already allowed: it never
asks for a permission itself. Exit codes: 1 nothing to say (no location fix
yet, no AirPods connected, no such file), 2 wrong arguments, 3 the launcher
isn't allowed it, 4 the launcher isn't running or didn't answer.
`omalauncher --help` has the details. The coding agents are told about it, so
you can ask one to tell you when a long task is done. `phone`, its name before 0.20, still works.

`omalauncher screen` needs the build from GitHub or F-Droid and "screen lock
and agents" on in settings › permissions, an accessibility service Google Play
doesn't allow. With it an agent reads the screen and takes screenshots, and taps
and types in an app after you allow that app on a card that comes up. While a
voice conversation is going, its bubble then also floats over other apps: tap
to talk, hold to go back to the conversation, drag it onto the × to end it.

### Phone files

The launcher asks for no storage permission. Linux has `/sdcard`, but Android
shows it only the files Linux saved there itself: what it puts in
`/sdcard/Download` or `/sdcard/Documents` (pictures in `/sdcard/Pictures`), your
other apps see too (Android 11 and newer). For your own photos, downloads and
documents, add folders at the top of settings, permissions, in Android's folder
picker. Files shows them under "phone folders", where you can open, copy, move,
rename and delete files and copy them to and from Linux; agents reach them
through the `omalauncher` commands above. Android keeps the access until you
remove the folder there.

Files also get into Linux from Android's share sheet: while Linux is installed,
other apps' share sheets list **Linux**, and what you share there is saved in
Linux's `~/Downloads`, where `omalauncher pick` saves what you pick. A link or
text becomes a small `shared-<date>-<time>.txt` file.

Touch input in Linux windows: tap is a left click, long press is a right
click, drag scrolls; apps with touch support (foot, GTK) get real touch.

### Keyboard and gamepad

| Keys | Where | What it does |
| --- | --- | --- |
| Super+D | home | the app drawer |
| Super+T | home | a terminal |
| Super+Down | home | the swipe-down panel |
| Super+1..9 | home | home pages |
| Super+W | Linux window | close it |
| Super+Esc, gamepad B | Linux window, terminal tile | leave it without closing it, since Esc itself is theirs (the gamepad's buttons stay the launcher's) |
| Arrows, Tab, D-pad | home, drawer, panels, widgets | move between tiles and what takes taps, past the first or last tile to the next page |
| Right / Left | widget | into its own buttons / back out to its tile |
| Up | the bar | back to the tiles, or into the open drawer |
| Enter (A) | tile | open it; on a terminal tile, go into it, then type into it or restart it once it has exited |
| Menu, or hold Enter | tile | long-press it, which selects a home tile for editing |
| Esc (B) | drawer, panel, widget screen | close it, like Back |
| Arrows, Page Up/Down | long text (a license, a file being shared) | scroll until it has all been shown, a screenful at a time with Page Up/Down |
| Enter, then arrows | pages screen | pick a page up by its ≡ and move it, until Enter or Esc puts it down |
| Menu | notification in the swipe-down panel | dismiss it |

Android keeps Super on its own, Super+Space, Super+A and Super+Enter for
itself, so Omarchy's Super+Space and Super+Enter can't be used.

## Building

```sh
./scripts/fetch-proot.sh          # Termux's proot, built with patches/proot -> app/src/main/jniLibs (needs bsdtar, python3)
JAVA_HOME=<JDK 17> ./scripts/fetch-sherpa.sh  # sherpa-onnx, voice's speech recognition -> app/libs (needs unzip)
./gradlew :app:installFossDebug
# optional: skip the 830 MB download on the device
adb push ArchLinuxARM-aarch64-latest.tar.gz /sdcard/Android/data/dev.omalauncher/files/
```

Tests: `./gradlew :owl:test :app:testFossDebugUnitTest`. `./gradlew :owl:owlJar`
builds `owl/build/cli/owl.jar`, the checker the widget store's CI runs.

In debug builds you can launch guest commands with
`adb shell am start -n dev.omalauncher/.MainActivity --es exec foot`.

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): the compositor, rendering, GPU
  acceleration, and how updates reach existing installs
- [docs/RELEASING.md](docs/RELEASING.md): Play releases and store assets
- [app/src/main/assets/widgets/README.md](app/src/main/assets/widgets/README.md):
  the widget language
- [AGENTS.md](AGENTS.md): working on the code, as a person or a coding agent:
  build and test, the rules for changes, commit style

## Layout

- `app/`: the Android app (Kotlin, Jetpack Compose, and the JNI bridge in `src/main/cpp`)
- `owl/`: the widget language and the `owl` command line, plain Kotlin
- `art/`: SVG masters for the app, agent and store icons
- `store/`: Play listing sources (screenshot frames, privacy policy)
- `fastlane/`: the Play listing and the upload lanes
- `scripts/`: fetching proot and theme colors, rendering icons, screenshots and widget previews

## License

MIT, see [LICENSE](LICENSE), for Omalauncher's own code and artwork. The
coding agents' logos, the symbol font and Omarchy's theme colors are not
covered; [THIRD_PARTY.md](THIRD_PARTY.md) lists them with their sources and
licenses. The app also ships proot (GPL-2.0, built from Termux's source with
`patches/proot`), talloc and libandroid-shmem (LGPL-3.0 and BSD-3-Clause,
built from source the way Termux builds them) and libghostty-vt (MIT) with what it builds in, listed in
the app under settings › licenses.

Omalauncher is an independent project and is not affiliated with or endorsed
by Omarchy, Arch Linux, or the makers of the coding agents it installs.
