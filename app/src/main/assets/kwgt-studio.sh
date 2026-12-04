#!/bin/bash
set -euo pipefail
umask 077

die() { echo "omalauncher-kwgt-studio: $*" >&2; exit 1; }
kwgt() { omalauncher kwgt "$@"; }

usage='usage: omalauncher-kwgt-studio [--profile music|graphite] <slug> [title [exact-app-component-for-music]]'
profile=music
if [[ ${1-} == --profile ]]; then
  [[ $# -ge 3 ]] || die "$usage"
  profile=$2
  shift 2
fi
case "$profile" in
  music) face_asset=face-example.owl; preset_asset=preset-interactive.json; top='24%' ;;
  graphite) face_asset=face-graphite.owl; preset_asset=preset-graphite.json; top='7%' ;;
  *) die "$usage" ;;
esac
[[ $# -ge 1 && $# -le 3 && ( $profile == music || $# -le 2 ) ]] || die "$usage"
slug=$1
[[ $slug =~ ^[a-z0-9][a-z0-9-]{0,47}$ ]] || die 'use a lowercase slug of 1–48 letters, digits or hyphens'
title=${2-}
component=${3-}
if [[ $# -ge 2 ]]; then
  jq -en --arg t "$title" '$t | length > 0 and length <= 80 and (test("^[[:space:]]|[[:space:]]$|[[:cntrl:]]") | not)' >/dev/null || die 'supply a trimmed preset title of 1–80 characters'
fi
[[ $# -lt 3 || $component == ?*/?* ]] || die 'supply an exact installed app component, including its activity'

config="$HOME/.config/omalauncher"
assets="$config/kwgt"
widgets="$config/widgets"
face="kwgt-studio-$slug.owl"
root="$HOME/.local/state/omalauncher/kwgt-studio"
state="$root/$slug"
mkdir -p -- "$root" "$widgets"
exec 9>"$root/.lock"
flock -n 9 || { echo 'another KWGT Studio operation is running; retry when it finishes' >&2; exit 75; }
work=$(mktemp -d -- "$root/.run.XXXXXXXX")
publish=
trap 'rm -rf -- "$work"; if [[ -n $publish ]]; then rm -f -- "$publish"; fi' EXIT

kwgt pages >"$work/pages"
screen=$(jq -er '.screen | strings | select(length > 0)' "$work/pages") || die 'kwgt pages did not identify this screen'
if [[ ! -e $state ]]; then
  [[ ! -e "$widgets/$face" && ! -L "$widgets/$face" ]] || die "a widget file already uses $face; choose another slug"
  page=$(jq -er '.newStudioFacePage | numbers | select(. == floor and . >= -1000 and . <= 0)' "$work/pages") || die 'no globally free OWL face page within the supported range'
  jq -e --arg face "$face" --argjson page "$page" '.pages | type == "array" and all(.[]; .page != $page and .face != $face)' "$work/pages" >/dev/null || die 'the proposed page or face is already in use'
  mkdir -p -- "$work/new/source"
  [[ $(grep -Fxc '  page: 99' "$assets/$face_asset") == 1 ]] || die 'the installed OWL template lacks its unique page line'
  sed "s/^  page: 99$/  page: $page/" "$assets/$face_asset" >"$work/new/face.owl"
  cp -- "$assets/$preset_asset" "$work/new/source/preset.json"
  if [[ $profile == music ]]; then
    mkdir -p -- "$work/new/source/bitmaps"
    for image in music weather apps; do
      cp -- "$assets/bitmaps/$image.png" "$work/new/source/bitmaps/"
    done
  fi
  jq -n --arg screen "$screen" --argjson page "$page" --arg title "$title" --arg component "$component" --arg profile "$profile" \
    '{screen:$screen,page:$page,title:$title,component:$component,profile:$profile}' >"$work/new/input"
  mv -T -- "$work/new" "$state"
fi
jq -e --arg s "$screen" --arg t "$title" --arg c "$component" --arg profile "$profile" \
  '.screen == $s and .title == $t and .component == $c and (.profile // "music") == $profile' "$state/input" >/dev/null || die 'this slug belongs to another screen or request; retry with its original screen, title, profile and component'
page=$(jq -er '.page | numbers | select(. == floor and . >= -1000 and . <= 0)' "$state/input")
if [[ ! -e "$widgets/$face" && ! -L "$widgets/$face" ]]; then
  [[ ! -e "$state/session" ]] || die "the original face $face is missing"
  publish=$(mktemp -- "$widgets/.kwgt-studio.XXXXXXXX")
  cp -- "$state/face.owl" "$publish"
  kwgt pages >"$work/fresh-pages"
  jq -e --arg s "$screen" --arg f "$face" --argjson page "$page" '.screen == $s and .newStudioFacePage == $page and all(.pages[]; .page != $page and .face != $f)' "$work/fresh-pages" >/dev/null || die 'the reserved page is no longer available; nothing was published'
  mv -nT -- "$publish" "$widgets/$face"
  [[ ! -e $publish ]] || die "another file claimed $face"
  publish=
fi
[[ -f "$widgets/$face" && ! -L "$widgets/$face" ]] && cmp -s -- "$state/face.owl" "$widgets/$face" || die "$face changed; Studio will not replace it"

if [[ -f "$state/session" && ! -e "$state/applying" && ! -e "$state/placement" ]]; then
  mv -T -- "$state/session" "$work/unsubmitted-session"
  if [[ -d "$state/payload" ]]; then mv -T -- "$state/payload" "$work/unsubmitted-payload"; fi
fi
if [[ -f "$state/session" ]]; then
  jq -e --arg f "$face" --argjson p "$page" 'any(.pages[]; .face == $f and .page == $p)' "$work/pages" >/dev/null || die 'the original face is no longer loaded on its assigned page'
else
  owl-check "$widgets/$face" >&2
  kwgt begin "$face" >"$work/session"
  jq -e --arg f "$face" --arg s "$screen" --argjson p "$page" --arg base "$assets/drafts/" '
    .face == $f and .screen == $s and .page == $p and
    (.draftId | strings | test("^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$")) and
    .draftDir == ($base + .draftId) and (.viewportDp.height | type == "number" and . > 0)
  ' "$work/session" >/dev/null || die 'kwgt begin returned an unexpected draft path, face, page, screen or viewport'
  mv -T -- "$work/session" "$state/session"
fi
token=$(jq -er .draftId "$state/session")
draft=$(jq -er .draftDir "$state/session")
if [[ $profile == graphite ]]; then
  height='46%'
else
  height=$(jq -r 'if .viewportDp.height >= 460 then "236dp" else "48%" end' "$state/session")
fi
if [[ -f "$state/placement" ]]; then
  id=$(jq -er .id "$state/placement")
  jq -e --arg f "$face" --argjson p "$page" --argjson id "$id" 'any(.pages[]; .face == $f and .page == $p and any(.kwgt[]; .id == $id))' "$work/pages" >/dev/null || die "widget $id is no longer on the original page"
else
  if [[ ! -d "$state/payload" ]]; then
    cp -R -- "$state/source" "$work/payload"
    tap=null
    if [[ -n $component ]]; then
      kwgt apps "$token" "$component" >"$work/apps"
      tap=$(jq -ec --arg c "$component" '
        map(select(.component == $c)) | select(length == 1) | .[0].tap |
        select(.type == "SINGLE_TAP" and .action == "LAUNCH_APP" and (.intent | type == "string" and length > 0))
      ' "$work/apps") || die 'no unique installed activity exactly matches the supplied component'
    fi
    jq -e --arg t "$title" --argjson tap "$tap" '
      if $t == "" then . else .preset_info.title = $t end |
      if $tap == null then . else
        select(([.. | objects | select(.internal_title == "LauncherButton" and .internal_type == "ShapeModule")] | length) == 1 and
               ([.. | objects | select(.internal_title == "LauncherShortcut" and .internal_type == "OverlapLayerModule")] | length) == 1) |
        walk(if type == "object" and .internal_title == "LauncherButton" then .internal_events = [$tap]
             elif type == "object" and .internal_title == "LauncherShortcut" then .config_visible = "ALWAYS" else . end)
      end' "$state/source/preset.json" >"$work/payload/preset.json" || die 'the installed interactive template is invalid'
    mv -T -- "$work/payload" "$state/payload"
  fi
  if [[ ! -e $draft && ! -L $draft ]]; then
    [[ ! -e "$state/applying" ]] || die 'the original draft files were removed after submission'
    mkdir -p -- "$assets/drafts"
    staged=$(mktemp -d -- "$assets/drafts/.studio.XXXXXXXX")
    if ! cp -R -- "$state/payload/." "$staged/" || ! mv -nT -- "$staged" "$draft" || [[ -d $staged ]]; then
      rm -rf -- "$staged"
      die 'could not publish the assigned draft'
    fi
  fi
  [[ -d $draft && ! -L $draft ]] && diff --no-dereference -qr -- "$state/payload" "$draft" >&2 || die 'the original draft has changed; refusing to overwrite or resubmit it'
  if [[ ! -e "$state/applying" ]]; then
    kwgt check-free "$token" '90%' "$height" center "$top" >"$work/check"
    jq -e --arg d "$token" --arg s "$screen" --arg f "$face" --argjson p "$page" --arg h "$height" --arg y "$top" '
      .operation == "checked" and .draftId == $d and .screen == $s and .face == $f and .page == $p and
      .placement.operation == "fits" and
      .placement.frame.width == "90%" and .placement.frame.height == $h and .placement.frame.left == "center" and .placement.frame.top == $y
    ' "$work/check" >/dev/null || die 'the launcher did not validate the proposed placement'
  fi
  touch -- "$state/applying"
  apply_result=0
  kwgt apply-free "$token" '90%' "$height" center "$top" >"$work/placement" || apply_result=$?
  if (( apply_result != 0 )); then
    echo "omalauncher-kwgt-studio: saved the original draft for $face; check kwgt pages before any new bind" >&2
    exit "$apply_result"
  fi
  jq -e --arg s "$screen" --arg f "$face" --argjson p "$page" --arg h "$height" --arg y "$top" '
    (.id | type == "number" and . > 0 and . == floor) and .screen == $s and .face == $f and .page == $p and
    .frame.width == "90%" and .frame.height == $h and .frame.left == "center" and .frame.top == $y
  ' "$work/placement" >/dev/null || die 'the launcher returned an unconfirmed placement; retry the same slug'
  mv -T -- "$work/placement" "$state/placement"
  id=$(jq -er .id "$state/placement")
fi
if kwgt inspect "$id" >"$work/inspection" &&
    jq -e --argjson id "$id" '.id == $id' "$work/inspection" >/dev/null; then
  jq --slurpfile checked "$work/inspection" '. + {inspection:$checked[0]}' "$state/placement"
else
  cat -- "$state/placement"
fi
