# OML home panels

On a grid page, OML can show an OWL strip in place of the app row (`dock`), the date and battery summary (`now`), or both (`combined`). The commands below run in the phone's Arch terminal. They use the launcher's existing OWL compiler and renderer. Full-screen faces and Studio keep their own layout.

## Try a new design

Read [strip.md](strip.md) and the example for your panel in `~/.config/omalauncher/widgets/examples/`. A panel file starts with `strip "name" {`. Keep work in progress outside the widgets directory. Preview runs the strip with live data, including any commands in its sources, so review the file first.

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

Open the PNG at the printed path. This shows the strip on a preview canvas. It leaves the installed panel in place. Check labels, icon spacing and both orientations. `android.strip.vertical` is true in the side rail for dock and combined layouts. Keep the summary horizontal.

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

- `status` prints the override path, its installed SHA-256 or `none`, and the path an export would read. Check the other slots too if a different strip is visible.
- `export` writes source to stdout. It reads the requested page file, then the global file for that slot, then the matching example. The example is editable starter code. Native settings and folders remain separate. Use a fresh destination outside the widgets folder to avoid truncating an existing file.
- `preview [file.owl]` prints a PNG path on success. Without a file it previews the export source. Each successful preview replaces the last candidate image for that slot. Copy the PNG if you want to compare versions. A preview uses temporary state, so values saved by the installed panel may differ.
- `apply file.owl` checks the candidate under a temporary name, installs it and checks the installed file again. If the second check fails, the CLI restores the previous source unless a newer edit intervened. This does not undo external actions taken by the strip itself.
- `reset` removes just the selected override file. Export its source before resetting if you may want it back. Removing an OWL file also clears that file's persisted data and private photo copies. The native dock, summary settings and original `strip.owl` remain intact.

The override files are `oml-dock.owl`, `oml-now.owl` and `oml-combined.owl` in the widgets directory. A page file adds the number, for example `oml-now-p2.owl`. Leave `oml-preview-*` names to the launcher. Each command accepts `--help`.

## Which panels appear

1. A page's combined strip takes both slots.
2. If the page has its own dock or summary, OML uses separate panels. The other slot falls back to its global single panel or the usual launcher setting.
3. Otherwise the global combined strip takes both slots when present.
4. Remaining pages use the global dock and summary independently, falling back to the normal controls for each missing slot.
