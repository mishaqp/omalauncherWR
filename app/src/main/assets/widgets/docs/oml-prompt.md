# OML home prompt

The native bar at the bottom of home handles app search and agent input.
Its appearance applies to all agents, including Codex, wherever the launcher
shows that bar. A change here leaves OWL pages, the terminal, Eta chat,
voice controls and permissions alone.

To hide the bar on the home grid, open Settings → Style and set Search
bar on home screen to Hidden, or set `show-prompt = false` under `[home]`
in `~/.config/omalauncher/style/style.toml`. The default is true. App
drawer search stays available. You can also long-press empty grid space and
open the app drawer. The native dock moves into the freed space.

For one main grid, use Settings → Pages → Edit page → Search bar.
In `[home]`, `page-styles = { 2 = { prompt = false } }` hides the bar on
grid 2. Set `prompt = true` to show it there even when `show-prompt` is false.
Remove only that page's `prompt` field to inherit the global choice.
Merge changes into any existing `page-styles` table. On a two-page spread
the first page controls the shared bar. Drawer search stays available.

## Example for an agent

To match a dark wallpaper with icy blue accents, read
`~/.config/omalauncher/style/style.toml` and the adjacent `defaults.toml`.
Check that the defaults include `[prompt]`. Merge only the requested keys
into the existing section, or append the section if missing. Preserve all
other settings. Keep the existing file available for undo.

```toml
[prompt]
background = "#080d16"
opacity = 0.94
foreground = "#f4f8ff"
muted = "#a9bad0"
accent = "#9cd6ff"
border = "#36475d"
border-focused = "#8bcfff"
border-width = 1
radius = 22
```

The launcher watches the file. Read it back and check `style/errors.txt`
under `~/.config/omalauncher/` for rejected values. A malformed file leaves
the previous style in place. Check the idle hint, typed text, cursor and
focused outline against the actual wallpaper. Only report a visual check if
you saw the native bar. An OWL preview alone cannot show it.

## Values and inheritance

Colors accept quoted `"#rrggbb"`, a theme name such as `"cyan"` or
`"color4"`, or `"theme"` for the inherited color. An unavailable named
color falls back to the same inherited color.

| Key | Effect | When omitted |
| --- | --- | --- |
| `background` | Fill color | Theme background |
| `opacity` | Fill only, 0 transparent to 1 solid | `widgets.opacity` |
| `foreground` | Typed text and idle voice icon | Theme foreground |
| `muted` | Hint, selector arrow and clear button | Theme secondary text |
| `accent` | Agent name, cursor, submit action and speech feedback | Theme accent |
| `border` | Idle outline | `widgets.border` |
| `border-focused` | Outline while typing or recording | `widgets.border-focused` |
| `border-width` | 0 to 8 dp, with a 2 dp minimum while focused or recording | `widgets.border-width` |
| `radius` | 0 to 24 dp, independent of global rounding | 16 dp times `corners.scale` |

Remove any override to inherit it again. Numeric values from −1 up to but
excluding 0 also inherit. A zero width hides the idle outline. A zero radius
makes the corners square. Wallpaper blur follows `widgets.frost`.
