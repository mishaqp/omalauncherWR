# Create or edit a Kustom Widget (KWGT)

KWGT is an Android widget rendered by Kustom Widget, not an OWL program. You can create it from a running Codex chat that can execute commands in the phone's Omalauncher Linux guest, including an existing GPT connection to that Codex. Don't ask the user to start a second agent. KWGT can share a regular home grid with OWL or sit over a full-screen OWL face.

## Use the current chat to build a new page

1. Run `omalauncher kwgt pages` to see the active phone screen, page IDs, loaded faces and grid sizes. For a new full-screen page, choose a **new** file in `~/.config/omalauncher/widgets`, use `face` with `page:` set to the returned `newFacePage`, and run `owl-check` on it. Do not edit the existing faces or replace `home/layout.toml` to add the new page. Leave areas of the artwork clear for the planned foreground widgets. The launcher loads the new file itself.
2. Run `omalauncher kwgt begin my-new-face.owl` when that face is loaded. Target it by filename, not by guessing a number. For a regular page use its ID, or `omalauncher kwgt begin new-grid` for the first widget on a new regular page. The response has `draftId`, `draftDir`, target page, columns and rows. If the launcher is still loading the new face, wait or use `kwgt pages` again. Never fabricate a draft token.
3. Use the draft below, then place it exactly with `omalauncher kwgt apply <draft-id> <columns> <rows> <x> <y>`. Width and height are counted in cells and `x` and `y` are logical grid indexes starting at zero. If the grid returns `turned: true`, those axes are swapped on screen. The launcher rejects out-of-bounds or overlapping placements instead of moving a different widget. Without `x` and `y` it chooses the first free spot. For another widget on the same OWL page, begin a new draft for the **same face**. Check the returned face, ID and cell before saying the widgets were placed.

If the Android system hasn't already allowed binds, the phone can show a permission notification while the same chat runs the command. The user only needs to approve Android's widget permission. If notifications are disabled, keep Home visible for that one approval and retry from this chat. KWGT Pro is needed. Do not open a second Codex, manually import the preset, or try to bypass Android permissions.

## Free placement on an OWL face

Use `omalauncher kwgt pages` and choose the exact face filename. For each face `viewportDp` is the available width and height in Android dp after insets and launcher padding. These are screen axes and are **not** swapped by `turned`. A normal home page still uses cells.

- Create with `omalauncher kwgt apply-free <draft-id> 80% 88dp center bottom-16dp` to center an 88dp-tall widget, use 80% of the available width, and leave 16dp at the bottom of the safe area.
- Move or resize with `omalauncher kwgt layout-free <draft-id> <width> <height> <left> <top>`. This keeps the same widget ID, preset and face. Width, height, left and top can be `dp` or `%` (left/width use the viewport's width, top/height its height). Both axes accept `center`, the horizontal axis also accepts `right` or `right-12dp`, the vertical axis `bottom` or `bottom-16dp`. Use `0dp` at the leading edge. To return to the grid, use `kwgt layout` with cell dimensions and coordinates.
- Check `frame.boundsDp` in the reply and in `kwgt pages` for the widget's visible bounds. The command rejects a requested frame that is outside the viewport or overlaps another widget. When the viewport shrinks, Home tries to move a colliding free overlay at the same size, leaving grid overlays fixed. If no such position is available, the overlays can still overlap. Free overlays draw above grid overlays, and higher Android widget IDs draw above lower ones in the same mode. These adjustments never change the saved frames or screen layouts.
- To edit the KWGT content, still use `kwgt apply <draft-id>` without dimensions. To move a freely placed widget use `layout-free` with the agent rather than dragging it on the grid.

## Design and apply the draft

1. Make the assigned draft directory and copy `preset-example.json` into it as `preset.json`. Give it a new title (up to 80 characters), author and description. Keep the unlocked `preset_info` format, `version: 11`, `pflags: 0`, and a `RootLayerModule` with a `viewgroup_items` array. Use width and height in Kustom design units, at about the aspect ratio of the occupied cells. The launcher does not draw the layers.
2. Replace the sample with the requested layout. `TextModule` uses `text_expression`, `text_size`, `text_align`, `position_offset_x` / `position_offset_y`, and `paint_color`. `ShapeModule` uses `shape_type` (such as `RECT` or `CIRCLE`), `shape_width`, `shape_height` and `paint_color`. Colors are `#AARRGGBB`. Omit the backing shape for a transparent background. `OverlapLayerModule` can group layers using its own `viewgroup_items`. Position against the canvas and leave room for labels and final Android widget padding, including on smaller screens.
3. Use actual Kustom formulas for data, for example `$df(HH:mm)$`, `$df(EEE d MMM)$`, `$bi(level)$%`, or `$wi(temp)$`. Look up less common modules and formulas in the Kustom documentation. Do not copy OWL syntax or promise a refresh rate that Kustom and Android do not guarantee. Show unavailable data honestly. To match the active Omalauncher theme, you can read `~/.config/omarchy/current/theme/colors.toml` if present. Don't alter the theme or existing widgets.
4. Put any images or fonts the design owns in `bitmaps/`, `fonts/` or `icons/` inside the draft. Reference bundled resources with `kfile://org.kustom.provider/<folder>/<filename>` and use the Kustom field for that resource. Use simple ASCII filenames, no links and no nested subdirectories. Standard assets include `.png`, `.jpg`, `.jpeg`, `.webp`, `.ttf` and `.otf`; icon-font metadata may be `.json`. Up to 32 assets, 8 MiB each, 16 MiB including the JSON. Do not embed local paths, private files or credentials in the preset.
5. After the user describes the widget, run the session's `omalauncher kwgt apply <draft-id> <columns> <rows>`. These are **home-grid cells**, e.g. `2 1`, `3 2` or `4 4` if the page has room. Do not pass an arbitrary file path. The launcher reads only the assigned draft, builds the `.kwgt` archive, binds a standard Android widget and asks KWGT to load the design. KWGT must be set up and have Pro enabled for its external preset action. Android may show its standard widget binding permission the first time. No manual import or Save is needed in KWGT.

First placement can take up to two minutes, including the Android permission dialog. A successful response contains the Android widget ID and `operation: placed`. If the requested size has no room, ask about a smaller size or start a new draft on a different page.

If the first `apply-free` lost its reply, retry the same draft with the same four frame values. When its frame and active preset still match, the launcher confirms the same widget ID without installing another widget or resending the preset.

Stopping the command with Ctrl+C or normal process termination cancels outstanding launcher work, including a pending Android permission dialog. It cannot undo a design already sent to Kustom. Check the existing widget and retry the same draft unchanged if confirmation was interrupted.

## Edit the same widget

After the first placement, change that draft and run `omalauncher kwgt apply <draft-id>` without dimensions. To return to a Codex-created widget later, long-press it and choose **Edit with** the selected agent. The launcher copies its last confirmed archive and assets into the new draft, including widgets made in `.panel.9`. Edits made separately in Kustom's editor are not read back. Don't start from the example or add a new widget in an edit session. Preserve the design and behaviors the user didn't ask to change.

From a remote chat without the original draft, take the widget's `id` from `omalauncher kwgt pages`, run `omalauncher kwgt edit <id>` and copy the returned `seedDir/.` into `draftDir` before editing. The same chat can do this with `mkdir -p` and `cp -R`. Remove the returned temporary `seedDir` after the copy succeeds. It works only for widgets whose confirmed presets were made by Omalauncher. To move or resize that same widget separately, use `omalauncher kwgt layout <draft-id> <columns> <rows> <x> <y>`. This keeps the preset, widget ID and page intact.

An edit does not rebind the widget or move it. `operation: updated` means KWGT confirmed the submitted design at the same Android widget ID. The launcher uses a revision stamp in the published KWGT metadata title for this check. Do not copy the revision stamp back into your draft. If KWGT has not even read the archive, the launcher can retire it and accept a retry. If KWGT read it but did not confirm, do not send a competing edit or duplicate the widget. Reapply the same draft unchanged to check for confirmation without submitting a duplicate. If KWGT remains stuck, after a device restart and once the previous preset is visible again the launcher can safely retry on the same widget.

## Open an installed app on tap

Run `omalauncher kwgt apps <draft-id> 'Clock'` (or use the actual app name, e.g. `'Часы'`) to look up that phone's installed launcher activities. Use the best matching result's **`tap` object** verbatim. It contains `type: SINGLE_TAP`, `action: LAUNCH_APP` and the correctly encoded Android `intent`. Never guess the package or class name. If more than one app genuinely matches the request, ask which one the user wants. The lookup does not open the app.

For a tap anywhere, put the object in `preset_root.internal_events`. For a particular area, put it in `internal_events` on that item under `viewgroup_items`. Replace a conflicting single tap on that same surface, including `KUSTOM_ACTION` when it opens Kustom's editor (`ADVANCED_EDITOR`). Remove the editor-opening event on the root when it would intercept the requested tap. Preserve unrelated actions on other layers. Save `preset.json` and apply to the existing widget without dimensions. The user can test the action by tapping their widget on Home, no manual Save in Kustom.

To make an OWL widget instead, use the separate OWL action and its documentation. `owl-check` checks OWL, not KWGT. The KWGT command validates the archive structure and checks the result, but cannot preview the artwork in the terminal.

- [Kustom formulas](https://docs.kustom.rocks/docs/reference/functions/)
- [Kustom resource URI reference](https://docs.kustom.rocks/docs/reference/resources/)
- [Kustom touch actions](https://docs.kustom.rocks/docs/common_issues/disable_touch_kwgt/)
