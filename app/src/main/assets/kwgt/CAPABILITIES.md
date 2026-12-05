# Kustom capabilities for Eta and Omalauncher

Use this catalog with [the KWGT workflow](README.md). KWGT is the Android widget renderer. OWL supplies full-screen pages and navigation. The supported Omalauncher path creates an unlocked Kustom preset from JSON and assets, binds it to a real Android widget, and asks Kustom to load it. Use this path without opening Kustom's editor or requiring Remote Editor, a LAN address, a token, root helpers, or LSPosed. Kustom must be installed and support external preset loading. On a new installation Android may still request widget binding permission.

The fields and examples below are grounded in the shipped `preset-example.json` and `preset-interactive.json`, the built-in presets and Komponents from Kustom Widget 3.82b621115, and the linked Kustom references. They are recipes for composing new designs, not claims that every option is available on every phone or that another Kustom app has a launcher integration.

Start with `kwgt_capabilities` in native Eta or `omalauncher kwgt capabilities` in Arch. Read `products.kwgt.versionName` and the bridge's reported capabilities for this Android profile. A supported operation is not an observed permission or a successful bind. In particular, `widget.notificationListenerListed` checks Kustom Widget's Android notification listener listing, not the current media session or any notification contents. Its value can be `true`, `false` or unknown (`null`). Find pages and widget IDs with `omalauncher kwgt pages` or Eta's live Home tools.

## Compose by intent

| What the user asks for | Design to start with | What to verify on Home |
| --- | --- | --- |
| “Open the widget, not its settings” | Keep a compact state and a detail state in one Android frame. Put the control outside both conditional groups. Remove the conflicting `ADVANCED_EDITOR` event from the root, leave unrelated taps alone | One tap switches the view, another can return, and neither opens the editor |
| “A screen with weather, a player and my app icons” | Separate OWL face with deliberate frames. Use one multi-state KWGT when views share a card, separate widgets when cards need independent placement. Use groups, palette globals, bundled glyphs, and real activity lookup for shortcuts | Cards stay in their frames, no unrelated page moved, each icon has its own touch target |
| “Calendar, battery, weather, or a quote card that changes by itself” | Bind semantic properties to real Kustom formulas. Use a stack for repeated readings, include a no-data state, and keep the layout legible at its actual size | The values respond to a real source change. An empty calendar, unknown charge temperature or missing cover does not display a made-up result |
| “Download and remember a result” | A Flow can fetch JSON or an image on demand or on a schedule. Keep the last successful data and its timestamp separate from the latest attempt. Use the existing data on failure and label it as cached | Online refresh changes the success time, offline refresh preserves it, and reconnecting fetches again |
| “A button outside KWGT changes the widget” | A launcher's OWL level 31 button can send `kwgtSignal`. The receiver reads `br(omalauncher,name)`. For another source use the matching documented broadcast namespace. A local KWGT tab instead uses `gv()` and does not need a bridge | Signal transport, an actual source-button tap, and the receiving state change are distinct checks |

Use the related [shipped examples and draft workflow](README.md) for wire fields. Native Eta recipes fit simple text, shapes, built-in data and app taps. For groups, SVG assets, custom formulas, imported Komponents, multi-state layouts or Flows, use a full preset draft in Arch when available. `kwgt_design` is not a full Kustom authoring tool. Never replace a requested interaction with a static image or hard-coded value.

A sample preset is reference material. Use an unlocked export that the user provided or that its author permits reusing. Inspect relevant `preset.json` layers, actions, Flows, resources and version before borrowing a block. Keep source attribution and reselect any app activity or calendar tied to another phone. Don't package unrelated actions or external dependencies, or replace a working widget with an imported example. The [xcy7e presets](https://github.com/xcy7e/KWGT-Widgets) show small real calendar, weather and player designs. [Multibox](https://4pda.to/forum/index.php?showtopic=1005948&st=960#entry113064337) illustrates how several views can share one screen.

## Choose the surface

| What the request needs | Where to build it |
| --- | --- |
| An Android widget that shows data and responds to single taps | KWGT on the home grid or free-placed on an OWL face |
| A whole independent screen, existing pages untouched | New full-screen OWL face. Place native KWGT card(s) in reserved frames when Kustom rendering is useful |
| Dock, gestures, swiping among pages, responsive navigation or smoother transitions | Use OWL or the host launcher. A KWGT widget does not handle arbitrary swipes, full native animations or Android window resizing on tap |
| One compact card that can show more details or switch views | KWGT with two conditional groups inside the **same** Android widget frame |
| Animated wallpaper | KLWP is a different Kustom app. Omalauncher's KWGT commands don't author or activate a KLWP wallpaper |
| A lock screen or a watch face | KLCK and KWCH are separate products. Do not treat either as a KWGT widget or as an existing Eta integration |

For a picture reference, make a short design plan with rows, card sizes, hierarchy, color and font choices, image assets, and a tap map. Specify page vs. panel state for each interaction. Use the actual phone's viewport, allow for Android widget padding, and design legible labels at the final scale. Walk that plan through the workflow, rather than installing a stock starter in place of a custom design.

## Preset building blocks

Use the format-11 skeleton for basic new designs. Preserve the format and the layers of an advanced export. Use the live list of `acceptedPresetFormats` and `minimumFlowPresetFormat`. The current bridge accepts formats 11–17, and Kustom 3.82 requires format 13 or later to keep `internal_flows`. The number alone does not make an invented module or Flow valid. Before applying, use `kwgt check` or `kwgt check-free` to verify the exact draft and any proposed new placement. Give each edit-worthy layer an `internal_title`. Create a transparent backing only when it serves sizing, and keep it passive. A property's formula uses its exact field key in both `internal_toggles` (value `10`) and `internal_formulas`. A global property binding uses `100` and `internal_globals`. Global values are declared in `globals_list`, read with `gv(name)`. Do not guess missing renderer fields.

| Block | Preset format and usage |
| --- | --- |
| Label, large time, short value | `TextModule` with `text_expression`, `text_size`, `text_align`, `paint_color`. Use `text_family` for an included font in `fonts/`. Use the default font when no suitable font is available |
| Card, gradient or circular badge | `ShapeModule` with `shape_type`, `shape_width`, `shape_height`, `shape_corners` for a rounded rectangle, `paint_color` in ARGB. Position with `position_offset_x` and `position_offset_y` |
| Compact bar, ring or dial ticks | Prefer the built-in `ProgressModule` when an export demonstrates its exact preset fields. The built-in CircularBattery uses a `ShapeModule` with `shape_type: "SLICE"` and formula field `shape_angle: "$360*bi(level)/100$"` |
| Analog clock | Center pivoted shape hands in overlap groups. Formula-driven `config_rotate_offset` in `config_rotate_mode: "MANUAL"` can use `$30*df(h)+0.5*df(m)$` and `$6*df(m)$`. Match the zero-angle direction to the initial shape orientation and check the preview. Do not promise second-by-second refresh |
| Card with picture, label and independent buttons | `OverlapLayerModule` with `viewgroup_items`. Child offsets are local to the group. Hold consistent outer dimensions across alternate views |
| Agenda, hourly forecast, labels in a row | `StackLayerModule` with `viewgroup_items` and `config_stacking` such as `HORIZONTAL_CENTER`. Use separate data indexes, clip long text and provide an empty state |
| Multicolored artwork, logo or avatar | `BitmapModule` with `bitmap_bitmap: "kfile://org.kustom.provider/bitmaps/name.png"`, `bitmap_width` and offsets. For an accepted SVG use the corresponding `name.svg` URI and `bitmap_mode: "VECTOR"`. Package the actual artwork and keep a placeholder if no avatar was supplied. Use original or licensed artwork |
| Themeable glyph | `FontIconModule` with `icon_set: "kfile://org.kustom.provider/icons/name.ttf"`, `icon_icon`, `icon_size` and `paint_color`. Package the matching `name.ttf` and icon map `name.json` in `icons/` and use glyph names from that map |
| Calendar grid and repeated marks | Use a known `SeriesModule` example such as the built-in VerticalMonth when its repeat mode fits. Alternatively generate your own repeated circles, rectangles or text and keep the count modest |
| Reusable visuals | Compose named groups with palette and sizing globals. Use a known `KomponentModule` export for nested components when needed, with explicit bindings for local globals |

Use original, self-contained SVGs for simple line icons, vector badges or weather glyphs. The Omalauncher draft packager accepts a limited SVG subset, including standard namespace SVG with basic shapes, paths, groups and solid colors. It does not accept external references, embedded images, scripts, CSS or document type declarations. See the [draft asset rules](README.md#design-and-apply-the-draft). Convert complex artwork to PNG at the required density, or use a custom icon font. An Iconify pack is another Kustom option, but remote assets may be unavailable offline. Kustom 3.82 has layer FX such as vignette and duotone for overlap groups. These effects do not turn KWGT into a live wallpaper and complex effects may draw slowly.

### Connect real actions

Place event objects under the clickable layer's `internal_events`. A circle can be the visual icon's larger tap target. Keep decorative elements passive and choose disjoint action areas. Remove the default root editor action only when it conflicts with the requested interactions.

- **Open an installed app.** Resolve the activity with `omalauncher kwgt apps <draft-id> '<name>'` and paste the returned `tap` JSON verbatim. It contains a `SINGLE_TAP` and validated app launch intent. Never guess the package or test by opening unrelated apps. An app that isn't installed can have a labeled placeholder or can be left out.
- **Switch tabs / expand details.** For a `SWITCH` named `weather`, the event is `{"type":"SINGLE_TAP","action":"SWITCH_GLOBAL","switch":"weather"}`. Enable `config_visible` as a formula and use `$if(gv(weather)=1,ALWAYS,REMOVE)$` and its complement on alternate content groups. Keep shared tab buttons outside those groups. For more than two views, follow a verified list/global export rather than inventing the event.
- **Control music.** Copy the shipped `MUSIC` events. Play/pause uses the default music action. Previous and next set `music_action` to `PREVIOUS` or `NEXT`. Use `$mi(state)$` to choose the icon or label, and hide controls when their action wouldn't be available.
- **Open a specified link.** Use `{"type":"SINGLE_TAP","action":"OPEN_LINK","url":"https://example.org/"}` with the actual requested destination. Do not invent deep link contracts or run the action merely to validate the preset.
- **Refresh weather.** The stock Agenda uses `{"type":"SINGLE_TAP","action":"KUSTOM_ACTION","kustom_action":"WEATHER_UPDATE"}`. A request to refresh does not guarantee updated provider data immediately.
- **Automate conditional work.** A tap can invoke a manual Flow. Other triggers include preset load, clock/schedule and formula changes. Use an export to match an exact trigger/action structure. Native recipes include a local image on tap, HTTP JSON through WebGet, and Send Data to publish a value. Simple tabs need only a global, not polling or network requests. Importing JSON is not a test of a Flow's behavior. [Flow reference](https://docs.kustom.rocks/docs/reference/flows/) · [JSON and image recipe](https://docs.kustom.rocks/docs/recipes/flows/jsonimage/) · [Send Data recipe](https://docs.kustom.rocks/docs/recipes/flows/sendvar/)

### Use real values with honest fallbacks

| Data | Formula examples | Fallback or boundary |
| --- | --- | --- |
| Time and date | `$df(HH:mm)$`, `$df(EEE d MMM)$`, `$si(alarmon)$` | Don't promise a one-second Home refresh. Fall back to the date if the next alarm is absent |
| Battery | `$bi(level)$%`, `$bi(charging)$`, `$bi(tempc)$`, `$bi(volt)$` | Battery temperature is not device or CPU temperature. Say which value is shown |
| Weather, forecast and sun | `$wi(temp)$`, `$wi(cond)$`, `$wi(icon)$`, `$wf(icon, 0)$`, `$ai(isday)$`, `$aq(index)$` | Weather source and configured location vary. Use an unavailable state if a field is empty; show the source or last update only if known |
| Music and artwork | `$mi(title)$`, `$mi(artist)$`, `$mi(state)$`, `$mi(cover)$`, `$mi(percent)$` | Use a no-track label and original fallback art. Android notification access and an active player session may be needed. Controls and artwork depend on the player |
| Calendar | `$ci(title, 0)$`, `$df("HH:mm",ci(start,0))$` | Check availability before showing time. Use a no-events/no-access state instead of inventing details |
| Phone and connectivity | `$si(darkmode)$`, `$si(wpcolor1)$`, `$nc(operator)$`, `$nc(wsig)$` | Availability varies with Android permissions and settings |
| Notifications | `$ni(count)$` | Use only for a requested design. Detail and per-app counters depend on notification access |
| Fitness | `$fd(steps)$` | Requires a compatible data source and its permissions. Play builds may require the separate KBooster plugin. Do not claim a missing measurement is zero |
| External data | `wg()` for a specified HTTP or RSS source, `br()` for published local broadcast values | Use data the user intended to make available. Don't embed credentials; use no-data states. Do not assume Eta or the launcher publishes a particular variable unless documented for the installed build |

For matching the launcher theme, read the current palette from `~/.config/omarchy/current/theme/colors.toml` if present and reuse it across the preset and face. Do not change the user's theme to generate a matching widget.

For a countdown, calculate from a start/end timestamp rather than counting renderer refreshes. KWGT's normal redraw cadence can skip intermediate seconds even while elapsed time remains correct. Fast requests a redraw every second while the display is on and costs more battery. Do not change the user's global update mode to finish a preset. For a reliably smooth effect, use an appropriate launcher-native surface or KLWP if the user wants wallpaper. [Update and battery behavior](https://docs.kustom.rocks/docs/general_information/battery_usage/) · [KWGT and KLWP](https://docs.kustom.rocks/docs/faq/faq_kwgt/)

## Finish, verify, and continue

1. Use [the native workflow](README.md). Check available pages first. Pick a fresh face name for a new design. Save the face name, draft ID, design inputs, intended frames and tap map before applying. Assign one slot per independent widget. If editing, resolve the exact existing ID and leave other widgets alone.
2. Keep the artwork and JSON in the assigned draft. Don't replace a reference image with its filename or overwrite an unrelated preset. Use the same draft and placement parameters when resuming an interrupted job. Re-read page and widget state first. If the matching widget is already placed, continue checking from that ID instead of installing a duplicate.
3. Keep the evidence separate. A draft **check** sees structure, assets and requested placement. **Apply and inspect** can confirm the exact Kustom revision and Android widget ID. The launcher uses Kustom's report, not a matching display name by itself. `archivedPresetFormat` and `archivedFlowCount` describe the archived preset. Kustom 3.82 documents `PRESET_LOADED` and the metadata/PNG provider. Use the bridge tools rather than assuming a specific event was received. [Preset-loaded event](https://docs.kustom.rocks/docs/developers/preset_loaded_broadcast/) · [Metadata and preview provider](https://docs.kustom.rocks/docs/developers/space_info_provider/)
4. Open **live frames** from `kwgt capture <id>` in an image tool to verify layout and live data. Use `--label before` and `--label after` for comparisons, and `--series` for visible update timing. Check sample timestamps and whether any frames were missed. Capture observes but does not perform a tap or prove what happens between samples. If a separate action was requested and executed, compare actual before/after states.
5. An optional **thumbnail** from `kwgt preview <id>` can help check design but may be cached. `owl-check` only previews the OWL layer. Neither replaces a real screen capture. Request one concrete on-phone observation if the current tools cannot see it. Use the temporary `kwgt probe` only for a requested transport test on the selected widget, and check restoration independently.
5. Report what was created or updated, on which page and ID, and what evidence exists for each relevant check. If Android actually needs approval or a data permission, name the specific missing step and preserve the draft for continuation.

[Kustom formulas](https://docs.kustom.rocks/docs/reference/functions/) · [Flows](https://docs.kustom.rocks/docs/reference/flows/) · [Icons and SVG](https://docs.kustom.rocks/docs/tutorials/font_icon_pack/) · [FX shaders](https://docs.kustom.rocks/docs/reference/shaders/) · [Loading presets](https://docs.kustom.rocks/docs/developers/load_preset_external/) · [Widget info and thumbnail](https://docs.kustom.rocks/docs/developers/space_info_provider/) · [KBooster](https://docs.kustom.rocks/docs/more/kbooster_plugin/)
