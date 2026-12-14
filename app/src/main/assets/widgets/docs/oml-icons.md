# OML grid and icons

Use these settings for the ordinary home grid, native favorite dock and
Studio shortcuts. For an OWL dock, summary or combined bar, see
[oml-panels.md](oml-panels.md). For the search and agent input bar, see
[oml-prompt.md](oml-prompt.md). A full-screen OWL face draws its own layout.

## Preview and apply a new grid

For a fixed grid, open Appearance and choose the columns and rows. You can
also open Preview layout with the current settings. This is useful if the
actual row count differs from the saved one. Review every grid page in the
preview. Tap an item to see its placement. The preview shows a diagram of the grid.
Full-screen OWL pages keep their positions.

Applying moves and resizes existing items within their limits. Overflow
goes to new pages at the end. If a widget cannot fit the requested grid,
choose a different size. The launcher keeps existing Android widget
bindings. A widget whose provider is unavailable keeps its last known
span. Automatic rows depend on the space available and the occupied cells.

Undo grid change restores one previous grid while the saved placements
still match. Moving items or editing the layout can invalidate undo.
Changes made directly in TOML use the file rules below. They do not open
the preview or run its packing algorithm. Do not promise that setting
`rows` in the file alone will compact a busy screen.

## Grid and native icon styles

Read `~/.config/omalauncher/style/style.toml` and the adjacent `defaults.toml`.
Save a copy before editing. Merge only the requested keys into their existing
sections, without duplicating section headers. This example uses a six-column
grid with ten rows and larger dock icons.

```toml
[home]
columns = 6
rows = 10

[icons]
home-scale = 95
home-labels = "auto"
home-shape = "rounded"
dock-scale = 115
dock-labels = "off"
dock-shape = "circle"
studio-scale = 100
studio-labels = "on"
studio-shape = "original"
```

- `columns` accepts 4–12, default 6. Changing it rescales horizontal cell
  positions and spans. Overlaps can move tiles. Keep the existing column
  count when only changing icons. Save `../home/layout.toml` too before
  changing columns. See [home.md](home.md) for restoring placements.
- `rows` accepts 4–20 or 0 for automatic sizing, the default. Occupied rows
  stay visible even when the requested number is smaller. The grid can use
  fewer rows to respect the minimum sizes of bound Android widgets when
  space permits. The setting itself stays unchanged. A foldable's
  separate unfolded layout keeps automatic rows and uses `unfolded-columns`.
- Under `[widgets]`, `gaps-in` accepts 0–24 dp and `gaps-out` accepts 0–48 dp.
  The grid reduces the inner gap when space is tight.
- Each `[icons]` prefix (`home-`, `dock-`, `studio-`) takes a whole-number
  `scale` of 50–150 percent, limited by available space. The default is 100.
  `labels` accepts `"on"` where labels fit, `"off"` or the default `"auto"`.
  Auto shows labels in tall grid cells and inside dock folders, and hides
  them on Studio shortcuts. The icon background `shape` accepts
  `"original"` (default), `"rounded"` or `"circle"`.

Read the saved file back and check `~/.config/omalauncher/style/errors.txt`.
Check actual home and dock spacing on the phone. OWL previews only show the
OWL content. To undo, restore the previous values or remove the keys you added.

## Replace an Android app icon in Arch

Use the exact Android package name. An override affects **all activities and
profiles of that package**, including clones. Pick a static PNG no larger
than 2 MiB and 2048 pixels per side. The command checks PNG chunks and
compressed rows using Perl with Compress::Raw::Zlib in Arch. If validation
fails the current override stays in place. Use regular files and directories.
For example, to replace the Firefox icon, first run `omalauncher icon list`.
It lists only existing overrides. If `org.mozilla.firefox` is listed, save its
current PNG to a fresh destination before replacing it.

```bash
omalauncher icon export org.mozilla.firefox > firefox-before.png
```

Apply the new PNG and verify the stored bytes.

```bash
omalauncher icon set org.mozilla.firefox firefox-new.png
omalauncher icon export org.mozilla.firefox | cmp firefox-new.png -
```

OML watches `~/.config/omalauncher/widgets/assets/oml-icons/PACKAGE.png`.
The launcher decodes the image separately. If decoding fails, it falls back
to the selected icon pack or app icon. Check the visible icon on the device.
Monochrome mode colors silhouettes. Export reads the stored PNG only.

To undo a replacement, set the saved PNG again. If there was no override,
run `omalauncher icon reset org.mozilla.firefox` to remove the override.
