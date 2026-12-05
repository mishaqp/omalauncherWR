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
       omalauncher kwgt capabilities
                                  installed Kustom apps and Android bridge availability
       omalauncher kwgt pages    home pages and grids on the active screen
       omalauncher kwgt inspect <id>
                                  confirm an existing KWGT and its placement
       omalauncher kwgt preview <id>
                                  request a temporary PNG from Kustom when available
       omalauncher kwgt capture <id|current|page:<number>|face.owl> [--series] [--label <name>]
                                  take a live launcher PNG and KWGT crop, or a timed 6-second series
       omalauncher kwgt begin [<page>|<face.owl>|new-grid]
                                  create a draft for the target in this session
       omalauncher kwgt edit <id> open a launcher-created KWGT draft for editing
       omalauncher kwgt probe <id> test Android signals on an existing KWGT and restore its preset
       omalauncher kwgt check <draft-id> [<columns> <rows> [<x> <y>]]
                                  validate draft and optional new grid placement without applying
       omalauncher kwgt check-free <draft-id> <width> <height> <left> <top>
                                  validate draft and new OWL face frame without applying
       omalauncher kwgt apply <draft-id> [<columns> <rows> [<x> <y>]]
                                  place a new sized KWGT draft, or update the
                                  existing widget without changing its size
       omalauncher kwgt layout <draft-id> <columns> <rows> <x> <y>
                                  move and resize the placed widget on its page
       omalauncher kwgt apply-free <draft-id> <width> <height> <left> <top>
       omalauncher kwgt layout-free <draft-id> <width> <height> <left> <top>
                                  place or move a KWGT on an OWL face, e.g.
                                  80% 88dp center bottom-16dp
       omalauncher kwgt apps <draft-id> <name>
                                  look up launch actions for installed apps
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

Words that start with - are kept for options; put -- before one meant as
a title, text or file (omalauncher notify -- "-5 degrees out").
/sdcard holds only files Linux put there itself (any in Download and
Documents); the rest of the phone's files are reached through the folders.
Times are Unix seconds unless the field names specify another unit. Prints
JSON and exits 0, or says why not on stderr:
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

[ $# -ge 1 ] || usage
case $1 in
  -h | --help | help) usage help ;;
  --version) set -- version ;;
esac
cmd=$1
shift
capture=
[[ $cmd == kwgt && ${1-} == capture ]] && capture=1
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
      if [[ -n $capture && ( $1 == --series || $1 == --label ) ]]; then
        words+=("$1")
      else
        echo "omalauncher: $cmd has no option $1 (put -- before a word that starts with -)" >&2
        exit 2
      fi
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
  kwgt)
    if [[ ${2-} == apply || ${2-} == check ]]; then
      [ $# -eq 3 ] || [ $# -eq 5 ] || [ $# -eq 7 ] || usage
    elif [ "${2-}" = apps ]; then
      [ $# -eq 4 ] && [ -n "$4" ] || usage
    elif [[ ${2-} == pages || ${2-} == capabilities ]]; then
      [ $# -eq 2 ] || usage
    elif [ "${2-}" = begin ]; then
      [ $# -le 3 ] || usage
    elif [[ ${2-} == edit || ${2-} == inspect || ${2-} == preview || ${2-} == probe ]]; then
      [ $# -eq 3 ] || usage
    elif [ "${2-}" = capture ]; then
      [ $# -ge 3 ] && [ $# -le 6 ] || usage
    elif [[ ${2-} == layout || ${2-} == apply-free || ${2-} == check-free || ${2-} == layout-free ]]; then
      [ $# -eq 7 ] || usage
    else
      usage
    fi
    ;;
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
if [ "$1" = kwgt ]; then
  trap 'rm -f -- "$inbox/$id.req" "$inbox/$id.ack" "$inbox/$id.done"' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  trap 'exit 129' HUP
fi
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
    trap - EXIT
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
