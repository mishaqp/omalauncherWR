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

Fit the content to the measured cells. For example, when a clock and battery
fill only the top of two tall tiles, try one row each or center the content.
Group related shortcuts, close accidental gaps and leave room for the wallpaper.
Align edges and baselines. Check long dates, small labels and contrast in the
user's language. Avoid duplicating information across widgets and the summary.

## Choose the surface

| Request | Where to work |
|---|---|
| An independent full-screen design | An OWL [face](faces.md) draws its own layout. Keep the existing pages and wallpaper unless the user asks to change them. |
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
run `owl-check` on changed widgets. Inspect the rendered PNG if available.
Check both placement and size after a grid change. Reread affected files and
check `home/errors.txt` and `style/errors.txt`. Correct clipping, overlaps or
unintended moves and recheck. An OWL preview shows only its own content.
Report which parts still need a visual or touch test on the phone.

After an interruption, check what took effect before repeating any action.
For undo, restore only the affected values and preserve later edits. A bar reset
removes the selected override and its private state. To temporarily show
the original bars across all grids, switch off custom OWL bars in Settings → Style.
