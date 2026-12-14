# OML home panels

On a grid page, OML can show an OWL strip or widget in place of the app row (`dock`), the date and battery summary (`now`), or both (`combined`). The commands below run in the phone's Arch terminal. They use the launcher's existing OWL compiler and renderer. Full-screen faces and Studio keep their own layout.

For native favorites dock presets, spacing, labels, shapes and app PNGs, read [oml-icons.md](oml-icons.md).
For the search and agent input bar, read [oml-prompt.md](oml-prompt.md).
Keep the original recent-app file `strip.owl` intact when changing OML panels.
The combined example [Night City](../examples/oml-night-city.owl) uses the phone's favorites, a localized date and a live battery indicator. Tap the date to switch between two rows and a compact dock. Tap the skyline for launcher settings or hold the date for battery settings. Hold an icon to open its menu.

## Use an ordinary OWL widget

To keep the app dock and put an OWL `widget` in the summary slot, use `now`.
Check `home.custom-panels`, the page mode and any combined override first.
Use `dock` to replace the app row, or `combined` to replace both slots.
Android widgets still need a grid.

Review the widget's commands, network access and automatic handlers before
previewing or applying it. Both commands run the widget. With a trusted,
compact `clock.owl` in the current folder, preview it for grid 1.
Use a fresh export path outside the widgets folder.

```bash
omalauncher combined status --page 1
omalauncher now status --page 1
omalauncher now export --page 1 > saved-summary.owl
omalauncher now preview clock.owl --page 1 --widget
```

Check the PNG, then install the copy when requested.

```bash
omalauncher now apply clock.owl --page 1 --widget
omalauncher now preview --page 1
```

The CLI prefixes the copy with `// oml-panel-widget-v1` on its own first line.
The original widget and its grid placement stay intact. The panel runs
independently and keeps separate saved state. Both copies may run the same
actions. Exports keep the header, so you can preview or apply them again
without `--widget`. Apply and reset protect unmarked widgets already using
the panel filename. Terminal and Browser widgets are unsupported.
Adapt tall content to the available bar height and check the result on the phone.

## Apps and folders

Declare `source s = android.strip`. For `dock` and `combined`, `s.apps` follows
the enabled favorite dock in its saved order. With favorites disabled it
uses recent apps. The launcher manages the favorites and folder contents.
Keep `open(a.key)` on tap and use the exact key supplied by the source.

A folder has `a.kind == "folder"`, its title in `a.name`, and `a.initials`
for drawing it when `a.hasIcon` is false. Its action list is empty.
Tapping it with `open(a.key)` opens the native folder. Avoid interpreting or
persisting folder keys. Check that a folder opens and launches its apps.

## Try a new strip

Read [strip.md](strip.md) and the example for your panel in `~/.config/omalauncher/widgets/examples/`. A strip file starts with `strip "name" {`. Keep work in progress outside the widgets directory.

**Preview executes code.** Preview and apply both load the strip with live data.
Review commands, network requests and automatic handlers before running either
operation. A temporary filename isolates saved panel state. It cannot undo
side effects such as a file write or network request.

```bash
mkdir -p ~/panel-work
cd ~/panel-work
omalauncher dock status
omalauncher dock export > saved-dock.owl
cp saved-dock.owl blue-dock.owl
```

Edit `blue-dock.owl`, then generate a preview.

```bash
omalauncher dock preview blue-dock.owl
```

Open the PNG at the printed path. This shows the strip on a preview canvas. It leaves the installed panel in place. Check labels and icon spacing. On the phone, test both orientations.
`s.vertical` is true in the side rail for dock and combined layouts.
Keep the summary horizontal. A dock or combined bar has up to a third of
the screen height or a quarter of its width in the side rail. A separate
summary has up to a sixth of the screen height. The preview canvas alone
cannot verify clipping or touch targets in the live grid.

Without `--page`, the change applies to grid pages by default. This example tries it only on grid page 2.

```bash
omalauncher dock apply blue-dock.owl --page 2
omalauncher dock status --page 2
omalauncher dock preview --page 2
```

Use the positive page number from `~/.config/omalauncher/home/layout.toml`, starting at 1 for the first grid. Page overrides follow the number when pages move. This command removes the override on that page.

```bash
omalauncher dock reset --page 2
```

Replace `dock` with `now` or `combined` for the other panels. For example, `omalauncher combined export > joined.owl` gives you a starting point for a single strip with the date, battery and apps.

## What each command changes

- `status` prints the override path, its installed SHA-256 or `none`, and the path an export would read. Check the other slots too if a different panel is visible.
- `export` writes source to stdout. It reads the requested page file, then the global file for that slot, then the matching example. The example is editable starter code. Native settings and folders remain separate. Use a fresh destination outside the widgets folder to avoid truncating an existing file.
- `preview [file.owl [--widget]]` prints a PNG path on success. Without a file it previews the export source. Each successful preview replaces the last candidate image for that slot. Copy the PNG if you want to compare versions. A preview uses temporary state, so values saved by the installed panel may differ.
- `apply file.owl [--widget]` checks the candidate under a temporary name, installs it and checks the installed file again. If the second check fails, the CLI restores the previous source unless a newer edit intervened. This does not undo external actions taken by the panel itself.
- `reset` removes just the selected override file. Export its source before resetting if you may want it back. Removing an OWL file also clears that file's persisted data and private photo copies. The native dock, summary settings and original `strip.owl` remain intact.

The override files are `oml-dock.owl`, `oml-now.owl` and `oml-combined.owl` in the widgets directory. A page file adds the number, for example `oml-now-p2.owl`. The launcher reserves `oml-preview-SLOT-omltmp-XXXXXXXXXX.owl` names for its temporary previews. Each command accepts `--help`.

## Visibility on one grid

Open Settings → Pages → Edit page to show or hide the dock and summary on a
main grid. In `~/.config/omalauncher/style/style.toml`, the equivalent keys are
`dock` and `now` in the page's entry in `home.page-styles`. For example, to hide
the dock and show the summary on grid 2, merge these fields into the existing
entry. Keep the other pages and any name, wallpaper and grid dimensions.

```toml
[home]
page-styles = { 2 = { dock = false, now = true } }
```

Omit a field to inherit the launcher setting. A hidden slot stays empty even
when an OWL panel is installed. A combined panel occupies both slots, so hiding
either slot hides the whole panel. Use separate panels to control them
independently. Showing a slot respects the custom OWL bars switch and keeps
each data source's settings. With no custom dock selected, `dock = true`
shows saved favorites if present, or the recent apps strip if enabled.

On a two-page spread the first grid controls visibility for both pages.
These settings leave the cover screen, separate unfolded layout and faces
unchanged.

## Which panels appear

In `home.page-styles` set `panels` for the chosen main grid. Changing the mode
keeps installed files and their data. Check `dock` and `now` visibility too.

- `"native"` uses built-in bars on this page.
- `"separate"` selects independent dock and summary overrides. Use this to show
  the new `now` widget while keeping a combined design for later.
- `"combined"` selects a single override for both slots.
- `"auto"` (default) follows the priority list below.

Missing overrides fall back to built-in bars where enabled.
To use built-in bars on all grids, switch off custom OWL bars
in Settings → Style or set `custom-panels = false` under `[home]` in `style/style.toml`.
Turn it on again to resume. On a two-page spread the first page with an override
in layout order selects the shared bar. A horizontal dock can use up to one third
of the screen height, a summary one sixth, and a vertical rail one quarter of
the screen width.

1. A page's combined panel takes both slots.
2. If the page has its own dock or summary, OML uses separate panels. The other slot falls back to its global single panel or the usual launcher setting.
3. Otherwise the global combined panel takes both slots when present.
4. Remaining pages use the global dock and summary independently, falling back to the normal controls for each missing slot.
