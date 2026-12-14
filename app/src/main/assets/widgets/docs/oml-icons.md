# OML grid and icons

Use these settings for the ordinary home grid, native favorite dock and
Studio shortcuts. For an OWL dock, summary or combined bar, see
[oml-panels.md](oml-panels.md). For the search and agent input bar, see
[oml-prompt.md](oml-prompt.md). A full-screen OWL face draws its own layout.

## Preview and apply a new grid

For a fixed grid, open Settings → Style and choose the columns and rows
under Home screen. If the actual row count differs from the saved one,
you can also open Preview layout with the current settings. Review every
grid page and tap an item in the diagram to see its placement.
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
gap-x = 6
gap-y = 8

[icons]
home-dp = 0
home-padding = 4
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
- `gap-x` and `gap-y` accept 0–32 dp. The default −1 inherits the widget
  gap. Each axis is limited by available space and Android widget sizes.
- Under `[widgets]`, `gaps-in` accepts 0–24 dp and `gaps-out` accepts 0–48 dp.
  The grid reduces the inner gap when space is tight.
- For home shortcuts and folders use `icons.home-dp` (0–96) and
  `icons.home-padding` (0–16 dp). A nonzero size replaces percentage
  scaling. The cell, insets and label limit the actual icon size. Check the
  measured grid and icon preview in Style before increasing the size.
  When icons look small on a 4×6 grid, check the actual row count first.
- Each `[icons]` prefix (`home-`, `dock-`, `studio-`) takes a whole-number
  `scale` of 50–150 percent, limited by available space. The default is 100.
  `labels` accepts `"on"` where labels fit, `"off"` or the default `"auto"`.
  Auto shows labels in tall grid cells and inside dock folders, and hides
  them on Studio shortcuts. The icon background `shape` accepts
  `"original"` (default), `"rounded"` or `"circle"`.

Read the saved file back and check `~/.config/omalauncher/style/errors.txt`.
Check actual home and dock spacing on the phone. OWL previews only show the
OWL content. To undo, restore the previous values or remove the keys you added.

## Edit one ordinary page

Open Settings → Pages → Edit page or long-press an empty cell and choose
Edit page. The preview lets you move tiles to free cells and resize widgets
within their provider limits. Apply saves the layout and style together.
The last change can be undone while the saved layout still matches.
A local grid stays in place when the shared grid is resized. A page that
cannot fit its contents in the requested grid needs a larger size.

Read the current `[home]` section of `~/.config/omalauncher/style/style.toml`
and [layout](home.md) before editing. The first tile page is 1. Count later
faces when finding a page number. Only ordinary pages on the main display
use `page-styles`. Preserve existing keys and all other entries.

```toml
[home]
page-styles = { 1 = { name = "Today", columns = 4, rows = 6, prompt = false }, 2 = { columns = 6, rows = 9 } }
```

Omit both grid values to inherit. Local columns range from 4 to 12 and rows
from 4 to 20, with 0 for automatic rows. Cells use the local width. Prefer
the editor for grid changes so it can check sizes before applying. Preserve
the opaque `wallpaper` value. Pick photos in the editor. For `dock`, `now`
and `prompt`, omit the flag to inherit the shared setting. Use the existing
`home-page` key to select the starting page.

A page ZIP contains a layout description and any local wallpaper. Use a
full desktop backup to transfer the desktop. Copying a page creates new
slots for Android widgets. Complete binding and configuration on the phone.
Only the OWL source file is duplicated. Check shared paths before changing
external assets.

## Native favorites dock

Use Settings → Style → Dock appearance, or edit the corresponding keys in
`style.toml`. A native design affects the enabled favorites dock only.
An active OWL dock or combined panel takes priority. Keep existing folders,
applications, OWL panels and unrelated style keys intact. These settings
also apply to the side rail. A full-screen OWL face controls its own icons.

```toml
[dock]
appearance = { preset = "neon", gap = 6, after = [2], extra = 20, center = false }
pages = { 2 = { preset = "glass", gap = 8 }, 4 = { preset = "minimal" } }
```

Each page number with an override has a complete independent design.
Changing the global style leaves these overrides in place. The first page in
a two-page spread selects the design. Remove only the desired page entry
to follow the global style. The native editor previews changes until Apply.
Save or load a single design as TOML with `version = 1` and
`[dock]` containing just `appearance`. This file has no app list.

- `preset` is `classic` (default), `glass`, `neon`, `minimal` or `custom`.
  Classic keeps the existing tile frame. Glass can blur a launcher wallpaper.
- `gap` is extra space between targets (0–48 dp, −1 for automatic).
  `align` takes `start`, `center`, `end` or `spread`. The latter distributes
  spare space. Long docks scroll. Touch targets stay at least 48 dp.
- `after` lists distinct one-based slots from 1 to 7 followed by `extra`
  space (0–80 dp). For a larger gap between two pairs choose `after = [2]`.
  `scales` accepts up to eight percentages from 60 to 150. These apply
  by position on top of `icons.dock-scale` and are limited by the slot.
- `center = true` highlights the middle app in an odd row. With an even
  count it adds 20 dp in the middle. `animate` toggles a short ring animation.
  `dots` toggles notification dots. Use `true` or `false` for these settings.
- `tint` and `background` accept theme colors or hex colors such as
  `"#648aff"`. Set `glow` and `opacity` from 0 to 100, `radius` from
  0 to 56 dp and `border` from 0 to 6 dp. Choose a non-classic preset
  to style the background. Use whole numbers throughout.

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
