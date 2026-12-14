# OML home screen

## Start with the live screen

Use the current request to choose the page and scope. Check the screen, page
number and orientation again after a pause. A reference image, old notes or a
request for ideas or a preview alone leave the installed design in place.

In Arch, paths below start at `~/.config/omalauncher/`. Read `home/layout.toml`
for page order and cells, `style/style.toml` for overrides and
`style/defaults.toml` for ranges. Back up affected files outside watched folders
before editing. Keep unrelated entries, app and folder keys and Android bindings.

## Design the page as a whole

For an open-ended redesign, choose a composition and carry it through. Use
`homeAppearance.grid` when available. `areaPx`, `cellPx` and `gapPx` give pairs
of horizontal and vertical measurements in pixels. `occupied` gives
`[kind, x, y, columns, rows]` with optional widget width and height in pixels.
`turned` swaps the screen axes. If the grid is missing or `partial` is true,
verify the full layout before using apparently free space.

Match requested Android widgets to installed providers before editing. See
[Android widgets](home.md#android-widgets) for selection and binding. Keep native
widgets on a grid even when the reference fills the screen. Measure again after
changing bars. Fit content to actual tile bounds, allow for padding and insets,
align edges and check long labels, touch targets and contrast in the user's language.

## Choose the surface

| Request | Where to work |
|---|---|
| An independent full-screen OWL design | An OWL [face](faces.md) draws its own layout. It cannot host Android widgets. |
| A background on one grid | Use Choose wallpaper in the page editor or preview `wallpaper_image` in `home_page` in API chat (1-based image or 0 to reset). Use only a photo chosen as wallpaper. Never set a path or invent a token. |
| A page mixing shortcuts, OWL tiles and Android widgets | On a [grid](home.md), use `android_widgets` when offered or `omalauncher android-widgets` in Arch. Inspect, list, preview, apply and verify after any system setup. |
| The native favorites dock | See [dock appearance](oml-icons.md) for presets, spacing, colors and per-page overrides. |
| A custom app row, summary, or both | Use [OML bars](oml-panels.md) with `dock`, `now` or `combined`. Use a `strip` or copy a `widget` with `--widget`. A [panel](panels.md) opens by gesture. |
| Grid spacing, icon size, labels, shape or package PNG | See [grid and icons](oml-icons.md). Native styles apply by area. A PNG override applies to every profile of the package. |
| Search or agent input | Use [prompt styling](oml-prompt.md) in `[prompt]` for appearance and `home.show-prompt` for global visibility. |

For one main grid, set `columns` and `rows` together. Merge them, `panels` and
`dock`, `now`, `prompt` into `home.page-styles` as needed. Use `dock.pages`
for native favorites. Check `home.custom-panels` and the relevant slots with
`omalauncher dock status`, `omalauncher now status` or `omalauncher combined status`.
Use `--page N` for a specific grid. Omitting it targets the global slot.
Page overrides take priority. Local commands have their own `--help`.

## Verify and recover

Review OWL before saving or previewing it because it can run code. In Arch,
run `owl-check` on changed widgets. Check `home/errors.txt` and `style/errors.txt`.
Inspect the final cells and bindings. An OWL PNG shows only that element.
Use a current Home screenshot to compare the full page with the reference.
Check the edges, background, clock, icons and bottom row for clipping or overlap.
Correct observed problems and recheck. Report any missing visual or touch checks.

After an interruption, check what took effect before repeating any action.
For undo, restore only the affected values and preserve later edits. A bar reset
removes the selected override and its private state. To temporarily show
the original bars across all grids, switch off custom OWL bars in Settings → Style.
