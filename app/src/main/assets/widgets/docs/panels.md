# Panels

Part of the widget docs: README.md, one folder up, comes first, and paths here are from the widgets folder.

A panel is a file of its own that a swipe on home opens: swiping up opens the app drawer, above the prompt bar;
swiping down brings one from the top. The default app drawer, `drawer.owl`, shows how a whole drawer is put together.
Edit the panel selected for swiping up to change the menu in use. The launcher ships one more, `controls.owl`, for swiping down (off until it's picked): the
phone's switches, the volume, what's playing, the next alarm and the notifications. Which panel each swipe opens
is picked in settings › gestures, or in style.toml as the panel's file name (see `defaults.toml`):

```toml
[gestures]
swipe-up = "my-drawer.owl"     # drawer.owl by default; "none" leaves the swipe to tapping the bar
swipe-down = "controls.owl"    # "none" by default: nothing until one is picked
double-tap = "voice.owl"       # "none" by default; "lock" locks the screen (GitHub and F-Droid builds)
```

A double tap counts where no tile takes the taps: empty space, or a face whose touch handlers don't take them.

The drawer is the panel picked for swiping up, else `drawer.owl`, else `.stock-drawer.owl`: the drawer as this
launcher ships it, which it keeps that way. So a drawer that's removed or stops compiling never locks anyone out of
their apps (a panel picked for swiping down that's broken opens nothing). Home's banner says which, and settings list it
with "(has errors)". Compare `drawer.owl` with `.stock-drawer.owl` to see what changed in the stock drawer since. With
nothing on swipe up, tapping the standard prompt bar still opens the drawer. With a custom or hidden bottom panel,
use **Find an app** in Home's long-press menu. On a fullscreen face with swipe up disabled, Android Back
opens that menu regardless of the bottom panel setting when nothing else needs Back.
Use `.stock-drawer.owl` as a read-only reference.
If it is the only working drawer, put improvements in `drawer.owl`. Preserve existing edits there, or copy
the stock file to that name if `drawer.owl` is missing.

Behind a panel the launcher draws the theme's background, as opaque as the panel's `opacity` says: from 0, home shows
through, to 1, solid; without one 0.97, so home barely shows (owl 13). `drawer.owl` and `controls.owl` both have 0.97. Leave
a panel's outer node without a `background` of its own, or it covers home whatever `opacity` is; a background on the
boxes inside it is fine.

Opening the drawer brings up the keyboard, so search is ready. For a drawer that's more for scrolling, `keyboard: false`
(owl 15) leaves it down: tap the prompt bar to search, and a hardware keyboard types into it as before. It's `true` or
`false` in the file, not an expression; a panel from the top has no bar, so there it changes nothing.

The drawer can read `d.searchOnly == true` from `android.drawer` (owl 30) when the native field is for app
search only. In this mode, hide actions for sending the query to an agent and use Enter to open an app result.
Test for `true` explicitly to keep the ordinary prompt on older launchers that do not supply this field.

In the Personal launcher (panel.5 and later), the native search field stays below the drawer. Since panel.6,
the footer takes its color from the visible bottom edge, including images, gradients and layered panels.
A transparent drawer uses the launcher theme. Set `backdrop` to choose a specific footer color.

To style search, add `drawerSearch` to the panel's existing `meta` block. All fields are optional.
This uses existing OWL metadata. Keep the file's current OWL level. Earlier builds ignore this hint.

`backdrop` colors the area around the field down to the gesture bar. `fill` colors the field itself.
`border` colors its idle outline. `accent` colors the cursor and the focused outline. Use OWL colors,
including `#RRGGBBAA` for partial opacity. For a transparent field without an idle outline set both
`fill` and `border` to `transparent`. The launcher keeps the text legible. Use the existing native input
with `query` and `onSubmit` when editing the drawer.

A panel that animates with `time` can say how many frames a second it needs with `fps:`, as a widget does (owl 19,
see docs/declarations.md).

```owl
panel "my drawer" {
  meta {
    owl: 11
    drawerSearch: { backdrop: #07182b, fill: transparent, border: transparent, accent: #43caff }
  }
  source d = android.drawer
  let shown = query == "" ? d.apps : rank(d.apps, query)
  // Enter in the prompt bar: open the best match when it names an app well, as the bar does; a sentence asks the agent.
  onSubmit: {
    if len(shown) > 0 && strongMatch(shown[0], value) {
      open(shown[0].key)
    } else if trim(value) != "" {
      ask(value)
    }
  }
  Grid {
    lazy: true
    weight: 1
    columns: 5
    for a in shown key a.key {
      Column { align: center; onTap: open(a.key); Image { src: a.icon; size: 52 }; Text { text: a.name; style: small } }
    }
  }
}
```

The launcher keeps what's around a panel: the backdrop, the panel following the finger as it opens, closing it by
pulling down past the top of its list (pushing up past the end, for one from the top), a tap on its empty space or
Back. The drawer sits above the prompt bar, which stays with its microphone and agent menu: `query` is the bar's text
as it's typed, and `onSubmit` runs on Enter with it as `value`; without `onSubmit`, Enter asks the agent. Only a
panel opened by swiping up has the bar: in one from the top, `query` stays "" and `onSubmit`, `enter` and `onKey` never run. `enter` is what the bar shows it does, like
`enter: opens ? "▸ open" : "⏎ ask"` ("" shows nothing). With a keyboard attached, the bar's Up, Down, Tab and
Shift+Tab go to `onKey` with `value` set to `up`, `down`, `tab` or `shift-tab`, so a panel can move its own
highlight (drawer.owl keeps a `pick`). Up and Down come only while what's typed is one line; in more, they move
between its lines. Without `onKey`, the keys stay with the bar and do what they do in any text field. `open(...)` and `appAction(...)` leave the
panel as opening an app from the drawer does, and `close()` slides it away. Besides `enter`, `opacity`, `keyboard` and
`fps`, a panel has no properties, title or icon; like an app's, its nodes are the screen's. Give a long list `lazy: true`.

## Drawer search bar

Settings › Gestures › Swipe up › Edit opens the agent for the menu and its bottom search field.
Settings › Appearance › Search bar › Edit with your agent starts with the field. Read the selected drawer,
`drawer-search-bar.owl` if it exists, and the guide before asking what to change. Opening either editor
keeps the current design and search mode. For a drawer restyle, match the field to the palette, outlines
and spacing of the menu. A change to a filter or sort order only needs the menu.

Read `home.drawer-search-bar` in `~/.config/omalauncher/style/style.toml`. **Standard** (the default)
takes colors from the open drawer and its `meta.drawerSearch`. For a color change in this mode, set the
hints in that drawer or let the footer inherit its bottom edge. **Custom (OWL)** also draws
`drawer-search-bar.owl`, a shared strip that can override those colors. Match any existing overrides and
artwork when restyling the menu. Use theme colors for details that should follow future theme changes.

For an edit to the field alone, keep its design in the strip. To use custom geometry or artwork, edit
the current strip, or create it from the example below if missing. Check each edited OWL file with
`owl-check`. Once the strip passes, activate it by setting only `drawer-search-bar = "custom"` under
`[home]` in the existing style.toml. The launcher picks up the changes automatically.
Switching back to **Standard** keeps the saved strip. The home dock in `bottom-panel.owl` is separate.

The file is a `strip`. Its nodes draw behind the real field, so use them for artwork such as gradients,
patterns or an icon. The launcher supplies the editable text, keyboard, clear button and submit behavior.
Keep the artwork clear of the text. For a painted icon, set `showIcon: false` and use `leadingInset` to
reserve its space. Keep contrast with the colors behind the input by setting `fill` to a matching base color.

The strip's `meta.drawerSearch` overrides individual drawer hints. Omitted colors follow the active drawer.
Options include `backdrop`, `fill`, `border`, `foreground` and `accent`. These accept OWL colors and
`transparent`. Set `borderWidth: 0` for a borderless field, including during input. The cursor stays visible.

| Field | Effect |
|---|---|
| `height` | Minimum row height, 48–88 dp |
| `radius` | Corner radius, 0–44 dp. Omit to use the launcher's corners |
| `borderWidth` | Outline thickness, 0–6 dp |
| `sideMargin` | Space on each side, 0–48 dp |
| `leadingInset` | Space before the icon or text inside the row, 0–64 dp |
| `textSize` | Size of the query and its placeholder, 12–28 sp |
| `placeholder` | Custom text for an empty field. Omit for the localized default |
| `showIcon` | Show the native magnifier (`true` by default) |

```owl
strip "Violet search" {
  meta {
    owl: 29
    drawerSearch: { height: 52, radius: 26, borderWidth: 0, sideMargin: 12,
      fill: #242135, foreground: #f5f2ff, accent: #c9bcff }
  }
  Box { fill: true; background: linear(0, 0, 1, 0, [#242135, #35304b]) }
}
```

Save and run `owl-check drawer-search-bar.owl` for the field preview on the current launcher theme.
Opening the app drawer shows the saved design over its own backdrop. A missing or invalid file falls back to standard search.
