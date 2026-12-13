#!/bin/bash
# omalauncher: the phone's location, calendar, AirPods and battery as JSON,
# notifications and Android's share sheet, and the phone folders the user let
# Linux reach, for agents and scripts (see PhoneBridge.kt). Only what the launcher was already allowed; nothing here
# asks. Drops a request into the launcher's inbox and waits.
# /usr/local/bin/phone, its name until 0.20, runs this too.
set -u
inbox=${OMALAUNCHER_INBOX:-/run/user/0/phone}

usage() {
  local out=2 code=2
  [ "${1-}" = help ] && out=1 code=0
  cat >&$out <<USAGE
usage: omalauncher location       {lat, lon, accuracy (metres), time}, approximate
       omalauncher calendar [days]
                                  the events still to come from today on, 14 days
                                  unless given: [{id, eventId, title, start, end,
                                  allDay, calendar, color, location}]
       omalauncher airpods        the connected AirPods: batteries, mode, settings
       omalauncher airpods <control> [value]
                                  off, anc, transparency, adaptive, next;
                                  conversation, oneBud, earDetection [on|off];
                                  adaptiveLevel <0-100>
       omalauncher battery        {level, charging, status, plugged, saver,
                                  temp, voltage, health, technology, cycles}
       omalauncher notify <title> [text]
                                  a notification on the phone (tapped, it opens
                                  the home screen); prints nothing
       omalauncher share <file>...
                                  Android's share sheet for the files, for the
                                  user to pick an app; prints nothing
       omalauncher folders        the phone folders you can reach: [{name}]; the
                                  user adds them in the launcher's settings
                                  (permissions)
       omalauncher ls [folder[/path]]
                                  what's in one: [{name, dir, size, modified}]
       omalauncher get <folder/path>... <dest>
                                  copies phone files or folders into Linux, as
                                  cp -r does; prints the paths written
       omalauncher put <file>... <folder[/path]>
                                  copies Linux files or folders into a phone
                                  folder, as cp -r does, leaving out links inside
                                  a folder; prints the paths written
       omalauncher pick [dir]     Android's file picker, for the user to choose
                                  files from anywhere on the phone (Download
                                  too); copies them into dir (~/Downloads) and
                                  prints their paths
       omalauncher devices        the connected devices (other phones, Omarchy
                                  computers), both ways: [{id, name, follows,
                                  theme, background, widgets}]; follows is "this
                                  phone" or "it". widgets: the synced ones
       omalauncher devices sync <device> theme|background on|off
       omalauncher devices sync <device> widget <name> on|off
                                  what syncs with one (by name or id); prints
                                  the list again
       omalauncher devices disconnect <device>
       omalauncher devices connect
                                  shows a code on the phone's screen for the
                                  user to scan with the other device, which asks
                                  them; the user confirms there, not you
       omalauncher-sync call <request>...
                                  a request to a device this phone follows, as
                                  JSON (omalauncher-sync --help lists them)
       omalauncher version        {version, versionCode, commands}
       omalauncher {icon} {list|set|export|reset}  per-app PNG overrides
       omalauncher {dock|now|combined} {export|preview|apply|reset|status}
                                  local OWL overrides, see the panel's --help

Words that start with - are kept for options; put -- before one meant as
a title, text or file (omalauncher notify -- "-5 degrees out").
/sdcard holds only files Linux put there itself (any in Download and
Documents); the rest of the phone's files are reached through the folders.
Times are Unix seconds. Prints JSON (plain text for local OWL commands)
and exits 0, or says why not on stderr:
  1  nothing to say (no fix yet, no AirPods connected, no such file...)
  2  wrong arguments
  3  the launcher isn't allowed it: a widget showing it asks, or Android's
     settings for the app (notifications: the launcher's settings, permissions;
     a phone folder: the launcher's settings, permissions)
  4  the launcher isn't running or didn't answer
USAGE
  exit $code
}

# The launcher doesn't know where this runs: Linux paths go to it as absolute ones.
absolute() {
  case $1 in
    /*) printf '%s' "$1" ;;
    *) printf '%s' "$PWD/$1" ;;
  esac
}

custom_icon() (
  set -euo pipefail
  umask 077
  export LC_ALL=C
  local widgets="$HOME/.config/omalauncher/widgets" op=${1-} pkg=${2-}
  local dir="$widgets/assets/oml-icons"
  help_icon() {
    cat <<HELP
usage: omalauncher icon list
       omalauncher icon set PACKAGE FILE.png
       omalauncher icon export PACKAGE > saved.png
       omalauncher icon reset PACKAGE

Overrides use static PNG files up to 2 MiB and 2048 pixels per side.
They cover all activities and profiles of this package, including clones.
List and export read only your overrides. Reset returns to the pack or app icon.
HELP
  }
  fail() { printf 'omalauncher icon: %s\n' "$*" >&2; exit 1; }
  invalid() { help_icon >&2; exit 2; }
  case $op in
    help|-h|--help) help_icon; exit 0 ;;
    list) [[ $# == 1 ]] || invalid ;;
    set) [[ $# == 3 ]] || invalid ;;
    reset|export) [[ $# == 2 ]] || invalid ;;
    *) invalid ;;
  esac
  valid() { [[ ${#1} -le 251 && $1 =~ ^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)*$ ]]; }
  [[ $op == list ]] || valid "$pkg" || invalid
  [[ -d $widgets && ! -L $widgets ]] || fail "missing or linked widgets directory"
  if [[ $op == set ]]; then [[ -f $3 && ! -L $3 ]] || fail "expected a regular PNG file"; fi
  local path target="$dir/$pkg.png"
  for path in "$widgets/assets" "$dir"; do
    if [[ ! -e $path && ! -L $path ]]; then
      case $op in
        reset|list) exit 0 ;;
        export) fail "no override for $pkg" ;;
        set) mkdir -- "$path" ;;
      esac
    fi
    [[ -d $path && ! -L $path ]] || fail "not a regular directory: $path"
  done
  if [[ $op == list ]]; then
    for path in "$dir"/*.png; do
      [[ -f $path && ! -L $path ]] || continue
      pkg=${path##*/}
      valid "${pkg%.png}" && printf '%s\n' "${pkg%.png}"
    done
    exit 0
  fi
  exec 9<"$dir"
  flock -n 9 || fail "another icon operation is running"
  [[ ! -L $target && ( ! -e $target || -f $target ) ]] || fail "invalid destination"
  case $op in
    reset) if [[ -f $target ]]; then unlink "$target"; fi; exit 0 ;;
    export) [[ -f $target ]] || fail "no override for $pkg"; cat -- "$target"; exit 0 ;;
  esac
  local tmp header size width height
  tmp=$(mktemp "$dir/.new-icon.XXXXXXXX")
  trap 'rm -f -- "$tmp"' EXIT
  head -c 2097153 -- "$3" >"$tmp"
  size=$(stat -c %s -- "$tmp")
  (( size >= 57 && size <= 2097152 )) || fail "invalid PNG file size"
  header=$(od -An -v -tx1 -N24 "$tmp" | tr -d '[:space:]')
  [[ $header == 89504e470d0a1a0a0000000d49484452* &&
    $(tail -c 12 "$tmp" | od -An -v -tx1 | tr -d '[:space:]') == 0000000049454e44ae426082 ]] || fail "invalid PNG"
  width=$((16#${header:32:8}))
  height=$((16#${header:40:8}))
  (( width > 0 && width <= 2048 && height > 0 && height <= 2048 )) || fail "invalid PNG dimensions"
  mv -T -- "$tmp" "$target"
  printf '%s\n' "$target"
)

panel() (
  set -euo pipefail
  umask 077
  local slot=$1 action=${2-} page= file= dir="$HOME/.config/omalauncher/widgets"
  panel_usage() {
    cat <<EOF
usage: omalauncher $slot export [--page N]
       omalauncher $slot preview [file.owl] [--page N]
       omalauncher $slot apply file.owl [--page N]
       omalauncher $slot reset [--page N]
       omalauncher $slot status [--page N]

Use a trusted OWL strip. Preview runs the strip and prints a PNG path.
Export prints OWL, using the example when no override exists.
Reset removes only the selected override. Export first to keep its source.
N is the positive grid page number in home/layout.toml.
See ~/.config/omalauncher/widgets/docs/oml-panels.md.
EOF
  }
  fail() { printf 'omalauncher %s: %s\n' "$slot" "$*" >&2; exit 1; }
  invalid() { panel_usage >&2; exit 2; }
  case $action in
    help|-h|--help) panel_usage; exit 0 ;;
    export|preview|apply|reset|status) shift 2 ;;
    *) invalid ;;
  esac
  while (( $# )); do
    case $1 in
      --page)
        [[ -z $page && ${2-} =~ ^[1-9][0-9]{0,9}$ ]] && (( $2 <= 2147483647 )) || invalid
        page=$2
        shift
        ;;
      -h|--help) panel_usage; exit 0 ;;
      --) [[ $# == 2 && -z $file && -n $2 ]] || invalid; file=$2; shift ;;
      -*) invalid ;;
      *) [[ -z $file && -n $1 ]] || invalid; file=$1 ;;
    esac
    shift
  done
  case $action in
    apply) [[ -n $file ]] || invalid ;;
    preview) ;;
    *) [[ -z $file ]] || invalid ;;
  esac

  local target="$dir/oml-$slot${page:+-p$page}.owl" global="$dir/oml-$slot.owl"
  [[ -d $dir && ! -L $dir ]] || fail "missing or linked widgets directory"
  regular() { [[ -f $1 && ! -L $1 ]]; }
  exists() { [[ -e $1 || -L $1 ]]; }
  digest() {
    local sum
    regular "$1" || fail "expected a regular file, got $1"
    sum=$(sha256sum < "$1") || fail "cannot read $1"
    printf '%s\n' "${sum%% *}"
  }
  local before= source=$target
  if exists "$target"; then
    before=$(digest "$target")
  elif exists "$global"; then
    source=$global
  else
    [[ ! -L $dir/examples ]] || fail "linked widgets/examples"
    source="$dir/examples/oml-$slot.owl"
  fi
  case $action in
    status) printf 'target=%s\ninstalled=%s\nexport=%s\n' "$target" "${before:-none}" "$source"; exit 0 ;;
    export) regular "$source" || fail "cannot export $source"; cat -- "$source"; exit 0 ;;
  esac
  if [[ -n $before && ( $action == reset || $action == apply ) ]]; then
    sed -n -E '/^[[:space:]]*(\/\/.*)?$/d; p; q' "$target" | grep -Eq '^[[:space:]]*strip([[:space:]]|"|$)' ||
      fail "the existing file is not a strip, move it first: $target"
  fi
  exec 9<"$dir"
  flock -n 9 || fail "another panel operation is running, try again"
  unchanged() {
    local current=
    if exists "$target"; then current=$(digest "$target"); fi
    [[ $current == "$before" ]] || fail "$target changed, export again"
  }
  if [[ $action == reset ]]; then
    unchanged
    if [[ -n $before ]]; then unlink "$target"; fi
    exit 0
  fi

  source=${file:-$source}
  local hash sub
  hash=$(digest "$source")
  [[ -d $dir/.check ]] || fail "missing .check, is OML running?"
  for sub in .check .errors .preview; do
    [[ ! -L $dir/$sub && ( ! -e $dir/$sub || -d $dir/$sub ) ]] || fail "invalid widgets/$sub"
  done
  local tmp draft pending= png
  tmp=$(mktemp -d "$dir/.oml-stage.XXXXXXXXXX")
  draft="$dir/oml-preview-$slot-${tmp##*.}.owl"
  refresh_stamp() {
    touch -- "$1"
    if [[ $(date -r "$1" +%s%3N) == "$(date -r "$2" +%s%3N)" ]]; then
      sleep 0.02
      touch -- "$1"
    fi
  }
  finish() {
    local rc=$? name=${draft##*/}
    trap - EXIT INT TERM HUP
    if [[ -n $pending && -f $target && ! -L $target && $(digest "$target") == "$hash" ]]; then
      if [[ -n $before ]]; then
        refresh_stamp "$tmp/original" "$target"
        mv -T -- "$tmp/original" "$target"
      else
        unlink "$target"
      fi
      echo "omalauncher $slot: reverted failed installation" >&2
    fi
    rm -f -- "$draft" "$dir/.check/$name.txt" "$dir/.check/$name.want" "$dir/.errors/$name.txt" "$dir/.preview/$name.screen.png"
    rm -f -- "$tmp/original" "$tmp/input" "$tmp/image"
    rmdir "$tmp"
    exit "$rc"
  }
  if exists "$draft"; then rmdir "$tmp"; fail "preview name in use"; fi
  trap finish EXIT
  trap 'exit 130' INT TERM HUP

  verify() {
    local path=$1 name=${1##*/} check="$dir/.check/${1##*/}.txt" report
    local -a lines
    png="$dir/.preview/$name.screen.png"
    [[ ! -L $check && ! -L $png && ! -L $dir/.check/$name.want && ! -L $dir/.errors/$name.txt ]] ||
      fail "linked preview files"
    report=$(owl-check "$path" 2>&1) || fail "check failed for $name: $report"
    regular "$check" && mapfile -t lines <"$check" &&
      [[ ${lines[0]-} == "sha256 $hash" && ${lines[1]-} == "result ok" &&
        ${lines[2]-} == "preview-skipped $hash the strip has no tile" &&
        ${lines[3]-} =~ ^screen\ $hash\ [1-9][0-9]*x[1-9][0-9]*$ ]] &&
      regular "$png" && [[ $(od -An -tx1 -N8 "$png" | tr -d '[:space:]') == 89504e470d0a1a0a &&
        $(digest "$path") == "$hash" ]] ||
      fail "expected a matching strip preview: $report"
    if [[ $report == *warning:* ]]; then sed -n '/warning:/p' <<<"$report" >&2; fi
  }

  cp -P -- "$source" "$tmp/input"
  [[ $(digest "$tmp/input") == "$hash" ]] || fail "source changed during copy"
  mv -T -- "$tmp/input" "$draft"
  verify "$draft"
  [[ $(digest "$source") == "$hash" ]] || fail "source changed while checking"
  if [[ $action == preview ]]; then
    local output="$dir/.preview/oml-$slot.candidate.png"
    cp -P -- "$png" "$tmp/image"
    regular "$tmp/image" || fail "invalid preview"
    mv -T -- "$tmp/image" "$output"
    printf '%s\n' "$output"
    exit 0
  fi
  if [[ -n $before ]]; then
    cp -P -- "$target" "$tmp/original"
    [[ $(digest "$tmp/original") == "$before" ]] || fail "previous source changed"
    refresh_stamp "$draft" "$target"
  fi
  unchanged
  if [[ $hash != "$before" ]]; then
    [[ $(digest "$draft") == "$hash" ]] || fail "preview changed before installation"
    pending=1
    mv -T -- "$draft" "$target"
  fi
  verify "$target"
  pending=
  printf '%s\n' "$target"
)

[ $# -ge 1 ] || usage
case $1 in
  icon) shift; custom_icon "$@"; exit $? ;;
  dock|now|combined) panel "$@"; exit $? ;;
  -h | --help | help) usage help ;;
  --version) set -- version ;;
esac
# No command has options yet: one given is refused, so adding some later breaks no script.
cmd=$1
shift
words=()
while [ $# -gt 0 ]; do
  case $1 in
    --)
      shift
      words+=("$@")
      break
      ;;
    -h | --help) usage help ;;
    -?*)
      echo "omalauncher: $cmd has no option $1 (put -- before a word that starts with -)" >&2
      exit 2
      ;;
    *) words+=("$1") ;;
  esac
  shift
done
set -- "$cmd" ${words[@]+"${words[@]}"}
case $1 in
  location | battery | version | folders) [ $# -eq 1 ] || usage ;;
  ls) [ $# -le 2 ] || usage ;;
  calendar) [ $# -le 2 ] || usage ;;
  airpods) [ $# -le 3 ] || usage ;;
  notify) [ $# -ge 2 ] && [ $# -le 3 ] && [ -n "$2" ] || usage ;;
  share)
    [ $# -ge 2 ] || usage
    args=(share)
    for f in "${@:2}"; do
      if [ ! -f "$f" ]; then
        echo "omalauncher: share: $f isn't a file" >&2
        exit 2
      fi
      args+=("$(absolute "$f")")
    done
    set -- "${args[@]}"
    ;;
  get)
    [ $# -ge 3 ] || usage
    set -- "${@:1:$#-1}" "$(absolute "${!#}")"
    ;;
  put)
    [ $# -ge 3 ] || usage
    args=(put)
    for f in "${@:2:$#-2}"; do
      if [ ! -e "$f" ]; then
        echo "omalauncher: put: no $f" >&2
        exit 2
      fi
      args+=("$(absolute "$f")")
    done
    set -- "${args[@]}" "${!#}"
    ;;
  pick)
    [ $# -le 2 ] || usage
    [ $# -eq 1 ] || set -- pick "$(absolute "$2")"
    ;;
  devices) [ $# -le 5 ] || usage ;;
  # A linked computer's request, from omalauncher-link (ComputerLink.kt); not for agents, so not in the usage.
  link) [ $# -ge 3 ] || usage ;;
  *) usage ;;
esac
if [ ! -d "$inbox" ]; then
  echo "omalauncher: the launcher isn't listening; is it running?" >&2
  exit 4
fi

# bash's own sleep and rm, where it has them, rather than starting them as
# programs: each start is slow under proot.
fast=
enable -f /usr/lib/bash/sleep sleep 2>/dev/null && fast=1
enable -f /usr/lib/bash/rm rm 2>/dev/null

id="${EPOCHREALTIME/./}-$$"
# Each ended by a NUL: a notification's text can span lines. Written in place, not
# moved there: the launcher reads it once it's closed.
printf '%s\0' "$@" >"$inbox/$id.req"

# The launcher says it has the request (.ack) at once; then it is only slow (AirPods
# can take a while to link up).
acked=
ms=0
while :; do
  if [ -f "$inbox/$id.done" ]; then
    reply=
    IFS= read -r -d '' reply <"$inbox/$id.done"
    reply=${reply%$'\n'}
    rm -f "$inbox/$id.done" "$inbox/$id.ack"
    case ${reply%%$'\n'*} in
      ok)
        [ "$reply" = ok ] || printf '%s\n' "${reply#*$'\n'}"
        exit 0
        ;;
      usage:*) code=2 ;;
      denied:*) code=3 ;;
      *) code=1 ;;
    esac
    echo "omalauncher: ${reply#*: }" >&2
    exit $code
  fi
  [ -n "$acked" ] || [ ! -f "$inbox/$id.ack" ] || acked=$ms
  if [ -z "$acked" ] && ((ms >= 5000)); then
    rm -f "$inbox/$id.req"
    echo "omalauncher: the launcher didn't take the request; is it running?" >&2
    exit 4
  fi
  if [ -n "$acked" ] && ((ms - acked >= 120000)); then
    rm -f "$inbox/$id.ack"
    echo "omalauncher: the launcher took the request but didn't answer in 2 minutes" >&2
    exit 4
  fi
  if [ -n "$fast" ] && ((ms < 500)); then
    sleep 0.01
    ((ms += 10))
  else
    sleep 0.1
    ((ms += 100))
  fi
done
