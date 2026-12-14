# OML home screen

## Start with the live screen

Use the user's current request to choose the target and scope. Earlier notes,
screenshots and filenames are references. A user can move tiles, change the
grid or switch screens between messages. Use only the access available in this
session. For ideas or a preview alone, leave the installed design in place.

For terminal work, paths below are relative to `~/.config/omalauncher/`.
Read the relevant parts of `home/layout.toml` for page order and cells, and
`style/style.toml` with `style/defaults.toml` for current overrides and defaults.
Check the screen, orientation and available space. Configured rows can differ
from usable rows. A snapshot can be partial. Avoid assuming that an unlisted
cell is free.

## Choose the surface

| Request | Where to work |
|---|---|
| An independent full-screen design | An OWL [face](faces.md) draws its own layout. Keep the existing pages and wallpaper unless the user asks to change them. |
| A page mixing shortcuts, OWL tiles and Android widgets | Use a [grid](home.md). Preserve existing Android slots. Adding or connecting a widget uses the launcher and may require user input. |
| The native favorites dock | See [dock appearance](oml-icons.md) for presets, spacing, colors and per-page overrides. |
| An OWL app row, date and battery, or both | Use [OML bars](oml-panels.md) with `dock`, `now` or `combined`. A `strip` draws a bar. A [panel](panels.md) opens by gesture. |
| Grid spacing, icon size, labels, shape or a package PNG | See [grid and icons](oml-icons.md). Native styles apply by area. A PNG override applies to every profile of the package. An OWL bar sets its own icon sizes. |
| Search or agent input | Use [prompt styling](oml-prompt.md) in `[prompt]` for appearance and `home.show-prompt` for visibility. The launcher handles input and voice. |

For bars, check `home.custom-panels` and the relevant slots with
`omalauncher dock status`, `omalauncher now status` or `omalauncher combined status`.
Use `--page N` for a specific grid. Omitting it targets the global slot.
Page overrides take priority. The local commands have their own `--help`
and can be available even when absent from `omalauncher version`.

## Verify and recover

Save copies of affected files outside the watched folders before editing.
Review OWL before saving or previewing it because it can run code. Inspect
the rendered PNG when available. After a change, reread the target and check
the relevant `errors.txt` beside the TOML file. Distinguish a successful save
from a visual or touch test on the phone.

After an interruption, check what took effect before repeating any action.
For undo, restore only the affected values and preserve later edits. A bar reset
removes the selected override and its private state. To temporarily show
the original bars across all grids, switch off custom OWL bars in Settings → Style.
