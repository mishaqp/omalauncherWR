# Omalauncher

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

### WR.65.1 · Eta UI Refinement

Open a new chat for **Quick actions**. The chevron remembers whether
you want them shown. Creating a desktop opens a local preview. The OWL
and project prompts fill the editor so you can review them before sending.

- Long-press a chat to pin, rename or delete it. In the history menu,
  choose compact rows or hide message previews. Conversation titles are
  shortened on the device. Renaming a chat never sends a request.
- Open **Tasks** from the chat menu to see active work and history.
  The settings button changes how many tasks can run at once.
- Expand a step to inspect the available command, result and elapsed time.
  Copy a reply or reopen an eligible text request as a draft. In OWL
  file history, compare saved versions before restoring a change.

[Compare WR.65 and WR.65.1 on Android 17](docs/WR65-1.md)

### WR.65 · Eta Workspace

Open **Eta** from the launcher bar and tap the window icon in the chat
header. **Workspace** controls the floating button, right-edge handle,
long-press menu, command line, search shortcut, pinned Hyprland sidebar
and monochrome panels. **Ask Eta** copies an app or a search into a draft.
Check it before sending. You can also add Eta to a Hyprland tile and
move, float or resize it like any other window.

Open the menu at the top left to search your history. The pencil starts
a new chat. Choose AMOLED, Graphite or the launcher theme under
**Settings → Appearance**. Tap a completed action group to inspect the
tools, results and elapsed time. Swipe wide Markdown tables horizontally.
The code block copy button copies the original code.

Try **Development desktop** for a terminal, browser and OWL memory monitor.
For a first offline test, choose a page and tap **Battery widget**. Check
the isolated rendering and placement. Edit the proposal and preview it
again, apply it or cancel.
**Restore layout** is available for the latest reversible change in this session.
Close a newly started terminal before undoing its layout. A changed
desktop or edited file can invalidate an old plan.

**Run locally** accepts `battery`, `development`, `owl app`, `oml`,
`hyprland` and structured actions. For example, this plan creates a
Hyprland desktop with two tiles. Page zero in a plan means the new page.

```json
[
  {"op":"create","kind":"hyprland"},
  {"op":"add","page":0,"kind":"terminal"},
  {"op":"add","page":0,"kind":"eta"}
]
```

- **Tasks** starts with two concurrent requests. Choose one to four or
  **Unlimited** for memory-based scheduling. Writes share a lock. Android
  can stop background work. Reopen interrupted tasks and check the last
  action before continuing. Opening a task never submits it again.
- **Memory and commands** stores private notes by account, desktop and
  project. Review older WR.64 project notes before saving them under
  an account. Clear a note and save to remove it. Save a local plan or
  a prompt, mark it as a favorite or add a shortcut to an OML page.
- **Access and privacy** controls native Eta tools and context sources.
  A selected window crop or terminal excerpt goes through review before
  attachment. Inspect it for private content before sending. External CLI
  agents keep their own access rules.
- Live Android and Linux windows use the existing WR services. For Android
  guests you still need Root or Shizuku. A return request can be declined
  by the system. Keep the guest open until the move is confirmed.

See [how Eta sessions and workspace plans work](docs/ARCHITECTURE.md#eta-workspace).

#### Eta Workspace on Android 17

These captures show the same chat on a clean AOSP emulator. A local
HTTP fixture supplied the example conversation. The launcher handled
the tools, layout, OWL previews and task transitions. Linux has yet to
be configured on this image.

<p>
  <a href="art/wr65-chat-full.png"><img src="art/wr65-chat-full.png" width="19%" alt="Full chat"></a>
  <a href="art/wr65-chat-compact.png"><img src="art/wr65-chat-compact.png" width="19%" alt="OML bottom sheet"></a>
  <a href="art/wr65-chat-tile.png"><img src="art/wr65-chat-tile.png" width="19%" alt="Hyprland tile"></a>
  <a href="art/wr65-chat-floating.png"><img src="art/wr65-chat-floating.png" width="19%" alt="Floating window"></a>
  <a href="art/wr65-chat-sidebar.png"><img src="art/wr65-chat-sidebar.png" width="19%" alt="Sidebar"></a>
</p>

- **Appearance** · [AMOLED](art/wr65-theme-amoled-chat.png) · [Graphite](art/wr65-theme-graphite-chat.png) · [Launcher](art/wr65-theme-launcher-chat.png) · [Selector](art/wr65-theme-graphite-selector.png)
- **Chat** · [Quick entry](art/wr65-eta-quick-entry.png) · [Search](art/wr65-search-opt-in.png) · [History](art/wr65-answer-history.png) · [Actions](art/wr65-answer-steps.png) · [Tool details](art/wr65-answer-tool.png) · [Code](art/wr65-answer-kotlin.png) · [Table](art/wr65-answer-table.png)
- **Workspace** · [Controls](art/wr65-workspace-hub.png) · [Review](art/wr65-development-review.png) · [After restart](art/wr65-development-restart.png) · [Battery widget](art/wr65-battery-home.png) · [OWL app preview](art/wr65-app-review.png) · [Running app](art/wr65-owl-app-increment.png)
- **Tasks** · [In progress](art/wr65-answer-active.png) · [In a tile](art/wr65-active-in-tile.png) · [Status capsule](art/wr65-active-tasks-capsule.png) · [Interrupted request](art/wr65-restored-interrupted.png)


### WR.64 · Android system integration

Set Omalauncher as the default home app and enable **App icon transitions**
in **Settings → System integration**. Keep the system launcher enabled for
Recents and system gestures. This option is off by default and needs no
extra permissions or modules.

Launch an app from the home grid, a folder, the app drawer, the recent
apps strip or a Hyprland icon, dock or tile. WR passes the measured icon
bounds to Android when available. For these launches the switch takes
precedence over the style's app animation setting.

When you swipe Home, WR answers the [Quickstep gesture contract](https://android.googlesource.com/platform/packages/apps/Launcher3/+/refs/heads/android17-release/quickstep/src/com/android/quickstep/FallbackSwipeHandler.java)
with the current bounds of the matching icon or folder on the visible
desktop. For example, an app launched in Hyprland can return to its icon
on an OML page. An item in the closed drawer cannot be a return target.
If the icon has gone or the match is ambiguous, Android handles the return.

WR remembers one launch in memory for up to 30 minutes. A matching request
uses that launch once. Locking the phone, changing launcher or turning off
the option clears it. An intermediate Home without a request allows a short
window to switch pages. The app and Android user must match. For another
profile WR additionally requires Android to identify the caller and confirm
its Recents permission. If the ROM hides the caller, WR declines that
profile’s request. WR sends only the reply token and bounds.
Android controls the trajectory and fade.

The settings screen shows the last outcome and session counts. In exported
home diagnostics, pair Quickstep events by request number within one process.
The log records the launch surface, destination, match type and outcome.
It omits package names, shortcut IDs, user IDs and coordinates.

Turn off **App icon transitions** to restore normal launches. The default
home action on that page opens Android's launcher chooser.

[System integration on an Android 17 emulator](art/wr64-settings.png)
shows three Quickstep requests, including a return from Hyprland to OML.

### WR.62 · Position and resize Hyprland windows

Drag a title to a neighbor’s edge. Release when the outline shows the split
you want. A local drop shares a boundary with that neighbor. The planner
checks the content size and tries to keep the other windows in place.
When no split fits, the outline disappears. A floating window stays free
and a tiled window returns to its slot.

Drag a divider from the line or its center grip. You can catch it again
during an animation. The finger that started the resize controls it until
release or cancellation. Adding and removing a tile preserves the existing
custom splits. The workspace adapts to rotation, large text, the panel and
the dock without replacing your saved layout.

Install the signed ARM64 pre-release over WR.61 to keep your data.

Android 17 emulator screenshots show the [snap preview](art/wr62-preview.png),
[the same three Android apps after docking](art/wr62-docked.png)
and [six tiles with Android and OWL](art/wr62-six.png).

### WR.61 · Resume interrupted work

Eta keeps compact tool results in long requests. It can read a retained
result in pages without running the tool again. If a change might have
happened before an interruption, check the result before giving a new
instruction. Preview, Send and Continue share the same attachment selection.

Older chats stay on the phone. Confirm the recipient before continuing a
chat that predates account tracking. Changing a Codex access token for the
same account keeps its chats. Changing an API key changes the recipient.

If Android refuses to return a Hyprland window while a system picker is
open, the tile stays available. Finish or dismiss the picker and try again.
The launcher checks the task on the main display before releasing its
virtual display. A stationary divider or a temporary lack of screen space
keeps your saved layout intact.

### WR.60 · Arrange windows by touch

Drag a title **to the edge of a tile** to split it left/right or above/below.
The outline shows the proposed placements. Release to apply. Drag to
a divider to insert a window, or to another tile's center to swap tiled windows.
At the very sides of the desktop, the numbered markers still move a window to
the adjacent Hyprland page.

Automatic tiling is the default. Hold a title and select **Floating window** for free
movement. Move a floating window to a highlighted edge to dock it again.
Drag a divider to resize both neighbors. Closing a tile frees its space.
When there isn't enough room to show every window, tap the window icons to
switch. Choose a layout in the appearance editor to return to its automatic
arrangement. Master & Stack, Dwindle and Grid keep their existing defaults.

WR.60 also includes upstream OWL fixes through `5f66f5da` for motion, compass
and step readings, a smaller Canvas text cache and terminal font caching.

See the Android 17 emulator screenshots of [the drop preview](art/wr60-preview.png),
[three OWL windows](art/wr60-tiles.png), [the space reclaimed after closing a window](art/wr60-reflow.png)
and [six tiles with three live Android apps](art/wr60-six.png).

Install the signed ARM64 release over WR.59 to keep pages and presets.
Save work in running apps before the update.

### WR.59 · Choose your home and arrange Hyprland windows

In **Settings → Pages**, choose **Set as home** on a regular page, an OWL
face or a Hyprland desktop. Home follows that page when you reorder pages.

New Hyprland desktops start empty. Existing desktops keep their windows.
Tap **+** or hold the background and choose **Add window**. A desktop
holds six windows, including hidden ones. Try two independent terminals,
files, music, a web page or a folder of app shortcuts. The agent tile opens
your chat or starts a new one. Web windows use the existing HTTPS viewer.
Pick an installed OWL widget or app to run it in a tile. Different OWL
components can run side by side using their usual permissions and state.

- Drag a title to swap tiles or to the side edge to move to another
  Hyprland desktop. Drag a divider to resize. Hold the title for a floating
  window, then drag its lower right corner to resize it.
- Choose whether the close button hides or removes each window. Use **+**
  to reopen a hidden window. Removing a terminal ends that session.
- Drag an Android app from the standard app list onto the wallpaper.
  You can also add a shortcut from **+**. The dock and the panel can be
  switched off independently. Tap with two fingers for the window menu
  when the menu button is hidden.
- Live apps still share the limit of three Android windows and one Linux
  window across desktops. Open the Linux program first, then select its
  running window.

Screenshots from the Android 17 emulator show
[two OWL apps and two widgets](art/wr59-owl.png),
[six windows](art/wr59-six.png), a [floating folder](art/wr59-floating.png),
[shortcuts and dock](art/wr59-dock.png) and the [home page setting](art/wr59-home.png).

Install the signed FOSS ARM64 APK over WR.58 to keep your data. Save open
work first. Android may end live sessions during an update.

### WR.58

This fork incorporates [Omalauncher through 0b5ce770](https://github.com/SimonSchubert/omalauncher/commit/0b5ce770e1b76fde84b37f0d953f2931e62d755f).

OWL 33 adds compass, steps, acceleration, rotation speed and environmental
readings. Check [sensor availability](app/src/main/assets/widgets/docs/android.md)
before displaying a value. A widget can request physical activity access
with `steps("request")` on a tap. Counting starts only after you grant access.
On supported devices the launcher can then count steps even while the widget
is hidden. Revoke physical activity access in Android settings to stop it.

### Android windows in Hyprland (experimental, FOSS)

1. In **Settings → Android windows**, enable the feature. Auto prefers root
   on Android 14 and later. Grant OML access in KernelSU or start
   [Shizuku](https://shizuku.rikka.app/) v13 or later and authorize OML.
   On Android 10–13 use Shizuku started via ADB. No Xposed module is needed.
2. Hold a tile title on a Hyprland page or use the window menu on the bar
   for a borderless tile. Choose **Replace content → Recent apps** for a
   running task or **Android app** for a new launch. Tap a row to place it.
   Repeat in other tiles for up to three Android windows across all pages.
3. Tap to focus a window. Use your usual keyboard and Back. Drag a title
   onto another window to exchange positions, or use the move menu to swap
   contents. Drag a divider to resize. If Android dismisses the keyboard
   in a small tile, maximize the tile and tap the field again.
4. **Move to Android** brings that task to the phone display. **Restore
   tile** releases its display and requests a return in the background.
   **Close** ends the embedded task. Save edits before closing.

Recent apps shows running, full-screen tasks from the current profile on
the phone display. A preview appears only when a suitable system thumbnail
is available. A transfer keeps the task ID. Android and the app decide what
survives a size or configuration change. If a move fails, **Open normally**
is a separate choice. Split screen, locked profiles and some apps or ROMs
can prevent a move. Protected content can appear blank.

Switching pages or hiding a window keeps its session. Restarting the
launcher does not reopen apps. A Linux window can occupy another tile.
Scale changes the render resolution, density changes the size of controls,
and the frame rate is a hint on Android 14 and later. Ordinary Android app
launches need no extra privileges.

Three test apps running on the Android 17 emulator in
[Master & Stack](art/wr57-master.png), [Dwindle](art/wr57-dwindle.png)
and [Grid](art/wr57-grid.png). The [Recent apps picker](art/wr57-recents.png)
shows an available thumbnail and a protected task without a preview.

### Diagnosing unlock and navigation delays

If a system swipe fails or home takes a long time to return, open
**Settings → Diagnostics → Save text report** soon afterwards. Choose where
to save the text file. Nothing is sent automatically. When reporting
a problem, mention whether a Linux or Android tile was active and
whether the same gesture worked on an ordinary page.

The report covers the last two launcher processes. It includes relative
timings for screen power, unlock, activity focus, frame delivery and
cancelled gestures. It contains no touch coordinates, input text, app
names, screenshots or raw stack traces. Android handles system gestures
outside the launcher, so the file cannot prove that Overview opened.

Compare the same home page before opening an Android tile, with the tile
on a different page, and after returning the app to Android. Flag 64
includes hidden Android sessions as of WR.56.1. `TOP_RESUMED` and
`FOCUS_IN` mark separate Android callbacks. `FOCUS_PENDING` means the main
thread handled a check at least one second after resume and the window
was still waiting for focus. `UNLOCK` records delivery of Android's
user-present broadcast, which may arrive late.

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
omalauncher version           # the launcher's version and the commands it has
```

It prints JSON and only uses what the launcher was already allowed: it never
asks for a permission itself. Exit codes: 1 nothing to say (no location fix
yet, no AirPods connected, no such file), 2 wrong arguments, 3 the launcher
isn't allowed it, 4 the launcher isn't running or didn't answer.
`omalauncher --help` has the details. The coding agents are told about it, so
you can ask one to tell you when a long task is done. `phone`, its name before 0.20, still works.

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
