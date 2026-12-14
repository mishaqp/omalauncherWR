#!/bin/bash
# omalauncher: the phone's location, calendar, AirPods and battery as JSON,
# notifications and Android's share sheet, and the phone folders the user let
# Linux reach, for agents and scripts (see PhoneBridge.kt). Android may ask for widget binding or setup.
# Drops a request into the launcher's inbox and waits.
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
       omalauncher android-widgets inspect [--page N]
       omalauncher android-widgets list [--page N] [--query TEXT] [--offset N]
       omalauncher android-widgets preview (--provider ID | --widget ID)
                                  [--page N] [--x X --y Y] [--w W] [--h H]
       omalauncher android-widgets apply PLAN
       omalauncher android-widgets status PLAN
                                  Existing main grids. Apply in foreground.
                                  Android may ask for permission or setup.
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
  local tmp
  tmp=$(mktemp "$dir/.new-icon.XXXXXXXX")
  trap 'rm -f -- "$tmp"' EXIT
  head -c 2097153 -- "$3" >"$tmp"
  command -v perl >/dev/null || fail "Perl is required to validate a PNG. The original icon was kept."
  perl -MCompress::Raw::Zlib=crc32,Z_OK,Z_STREAM_END,Z_BUF_ERROR - "$tmp" <<'PNG' || fail "PNG validation failed. The original icon was kept."
use strict;
use warnings;
open my $file, '<:raw', $ARGV[0] or exit 1;
my $png = do { local $/; <$file> };
exit 1 unless length($png) >= 57 && length($png) <= 2097152 && substr($png, 0, 16) eq "\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR";
my ($w, $h, $depth, $type, $compression, $filter, $interlace) = unpack('x16 N N C5', $png);
exit 1 unless $w && $w <= 2048 && $h && $h <= 2048;
my %channels = (0 => 1, 2 => 3, 3 => 1, 4 => 2, 6 => 4);
exit 1 if !$channels{$type} || $compression || $filter || $interlace > 1;
exit 1 unless $depth =~ /^(1|2|4|8|16)$/ && ($depth >= 8 || $type == 0 || $type == 3);
exit 1 if $type == 3 && $depth == 16;
my ($at, $idat, $palette, $data, $end) = (8, '', 0, 0, 0);
while ($at + 12 <= length $png) {
    my ($length, $name) = unpack('Na4', substr($png, $at, 8));
    exit 1 if $at + 12 + $length > length $png || $name eq 'acTL';
    exit 1 unless $name =~ /\A[A-Za-z]{2}[A-Z][A-Za-z]\z/;
    $data = 2 if $data && $name ne 'IDAT';
    my $block = substr($png, $at + 4, $length + 4);
    exit 1 if crc32($block) != unpack('N', substr($png, $at + 8 + $length, 4));
    if ($name eq 'IHDR') { exit 1 if $at != 8 || $length != 13 }
    elsif ($name eq 'PLTE') {
        exit 1 if $palette || $data || !$length || $length > 768 || $length % 3;
        exit 1 if $type == 0 || $type == 4 || ($type == 3 && $length / 3 > 2 ** $depth);
        $palette = $length / 3;
    } elsif ($name eq 'IDAT') {
        exit 1 if $data == 2;
        $data = 1;
        $idat .= substr($block, 4)
    }
    elsif ($name eq 'IEND') { $end = !$length && $at + 12 == length($png); last }
    elsif ($name =~ /^[A-Z]/) { exit 1 }
    $at += 12 + $length;
}
exit 1 unless $end && length($idat) && ($type != 3 || $palette);
my @passes = $interlace ? ([0,0,8,8],[4,0,8,8],[0,4,4,8],[2,0,4,4],[0,2,2,4],[1,0,2,2],[0,1,1,2]) : ([0,0,1,1]);
my ($expected, @rows) = (0);
my $indexed = $type == 3 && $palette < 2 ** $depth;
my ($paletteData, @indexedRows) = ('');
for my $pass (@passes) {
    my ($x, $y, $dx, $dy) = @$pass;
    next if $w <= $x;
    my $pixels = int(($w - $x + $dx - 1) / $dx);
    my $bytes = 1 + int(($pixels * $channels{$type} * $depth + 7) / 8);
    my $first = 1;
    for (; $y < $h; $y += $dy) {
        push @indexedRows, [$expected, $pixels, $bytes - 1, $first] if $indexed;
        push @rows, $expected;
        $expected += $bytes;
        $first = 0;
    }
}
my $inflate = Compress::Raw::Zlib::Inflate->new(-LimitOutput => 1, -Bufsize => 65536);
my $offset = 0;
while (1) {
    my $part = '';
    my $status = $inflate->inflate($idat, $part);
    exit 1 if $offset + length($part) > $expected;
    while (@rows && $rows[0] < $offset + length($part)) {
        exit 1 if ord(substr($part, shift(@rows) - $offset, 1)) > 4;
    }
    $paletteData .= $part if $indexed;
    $offset += length $part;
    last if $status == Z_STREAM_END;
    exit 1 unless length($part) && ($status == Z_OK || $status == Z_BUF_ERROR);
}
exit 1 if $offset != $expected || length($idat);
my @prev;
for my $row (@indexedRows) {
    my ($start, $pixels, $size, $first) = @$row;
    @prev = () if $first;
    my ($mode, @line) = unpack('C*', substr($paletteData, $start, $size + 1));
    for (my $i = 0; $i < $size; ++$i) {
        my $left = $i ? $line[$i - 1] : 0;
        my $up = $prev[$i] // 0;
        my $base = 0;
        if ($mode == 1) { $base = $left }
        elsif ($mode == 2) { $base = $up }
        elsif ($mode == 3) { $base = ($left + $up) >> 1 }
        elsif ($mode == 4) {
            my $corner = $i ? ($prev[$i - 1] // 0) : 0;
            my ($a, $b, $c) = (abs($up - $corner), abs($left - $corner), abs($left + $up - 2 * $corner));
            $base = $a <= $b && $a <= $c ? $left : $b <= $c ? $up : $corner;
        }
        $line[$i] = ($line[$i] + $base) & 255;
        for (my $shift = 8 - $depth; $shift >= 0 && $pixels > 0; $shift -= $depth, --$pixels) {
            exit 1 if (($line[$i] >> $shift) & ((1 << $depth) - 1)) >= $palette;
        }
    }
    @prev = @line;
}
PNG
  mv -T -- "$tmp" "$target"
  printf '%s\n' "$target"
)

panel() {
  set -euo pipefail
  umask 077
  slot=$1 dir="$HOME/.config/omalauncher/widgets"
  local action=${2-} page= file= widget= marker='// oml-panel-widget-v1'
  panel_usage() {
    cat <<EOF
usage: omalauncher $slot export [--page N]
       omalauncher $slot preview [file.owl [--widget]] [--page N]
       omalauncher $slot apply file.owl [--widget] [--page N]
       omalauncher $slot reset [--page N]
       omalauncher $slot status [--page N]

Use a trusted OWL strip or pass --widget with an ordinary OWL widget file.
Preview runs the code and prints a PNG path. Apply installs a separate copy.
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
      --widget) [[ -z $widget ]] || invalid; widget=1 ;;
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
    preview) [[ -z $widget || -n $file ]] || invalid ;;
    *) [[ -z $file && -z $widget ]] || invalid ;;
  esac

  target="$dir/oml-$slot${page:+-p$page}.owl"
  local global="$dir/oml-$slot.owl"
  [[ -d $dir && ! -L $dir ]] || fail "missing or linked widgets directory"
  regular() { [[ -f $1 && ! -L $1 ]]; }
  exists() { [[ -e $1 || -L $1 ]]; }
  digest() {
    local sum
    regular "$1" || fail "expected a regular file, got $1"
    sum=$(sha256sum < "$1") || fail "cannot read $1"
    printf '%s\n' "${sum%% *}"
  }
  before=
  local source=$target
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
  panel_kind() {
    LC_ALL=C awk -v marker="$marker" '
      NR == 1 { marked = ($0 == marker) }
      {
        for (;;) {
          if (block) {
            endAt = index($0, "*/")
            if (!endAt) next
            $0 = substr($0, endAt + 2)
            block = 0
          }
          sub(/^[[:space:]]+/, "")
          if ($0 == "" || substr($0, 1, 2) == "//") next
          if (!sub(/^\/\*/, "")) {
            if (!marked && /^strip([[:space:]"{]|$)/) print "strip"
            if (/^widget([[:space:]"{]|$)/) print (marked ? "marked" : "widget")
            exit
          }
          block = 1
        }
      }
    ' < "$1"
  }
  if [[ -n $before && ( $action == reset || $action == apply ) ]]; then
    case $(panel_kind "$target") in
      strip|marked) ;;
      *) fail "the existing file is not a strip or a marked panel widget, move it first: $target" ;;
    esac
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
  local sub source_hash
  source_hash=$(digest "$source")
  hash=$source_hash
  [[ -d $dir/.check ]] || fail "missing .check, is OML running?"
  for sub in .check .errors .preview; do
    [[ ! -L $dir/$sub && ( ! -e $dir/$sub || -d $dir/$sub ) ]] || fail "invalid widgets/$sub"
  done
  local png
  pending= checker=
  tmp=$(mktemp -d "$dir/.oml-stage.XXXXXXXXXX")
  draft="$dir/oml-preview-$slot-omltmp-${tmp##*.}.owl"
  refresh_stamp() {
    touch -- "$1"
    if [[ $(date -r "$1" +%s%3N) == "$(date -r "$2" +%s%3N)" ]]; then
      sleep 0.02
      touch -- "$1"
    fi
  }
  finish() {
    local rc=$? name=${draft##*/}
    trap - EXIT
    trap '' INT TERM HUP
    if [[ -n $checker ]]; then
      kill -TERM "$checker" 2>/dev/null || :
      wait "$checker" 2>/dev/null || :
    fi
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
    rm -f -- "$tmp/original" "$tmp/input" "$tmp/panel" "$tmp/image" "$tmp/report"
    rmdir "$tmp"
    exit "$rc"
  }
  if exists "$draft"; then rmdir "$tmp"; fail "preview name in use"; fi
  trap finish EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  trap 'exit 129' HUP

  verify() {
    local path=$1 name=${1##*/} check="$dir/.check/${1##*/}.txt" report
    local -a lines
    png="$dir/.preview/$name.screen.png"
    [[ ! -L $check && ! -L $png && ! -L $dir/.check/$name.want && ! -L $dir/.errors/$name.txt ]] ||
      fail "linked preview files"
    local code=0
    owl-check "$path" 9<&- >"$tmp/report" 2>&1 &
    checker=$!
    wait "$checker" || code=$?
    checker=
    report=$(<"$tmp/report")
    (( code == 0 )) || fail "check failed for $name: $report"
    regular "$check" && mapfile -t lines <"$check" &&
      [[ ${lines[0]-} == "sha256 $hash" && ${lines[1]-} == "result ok" &&
        ${lines[2]-} == "preview-skipped $hash the strip has no tile" &&
        ${lines[3]-} =~ ^screen\ $hash\ [1-9][0-9]*x[1-9][0-9]*$ ]] &&
      regular "$png" && [[ $(od -An -tx1 -N8 "$png" | tr -d '[:space:]') == 89504e470d0a1a0a &&
        $(digest "$path") == "$hash" ]] ||
      fail "expected a matching strip preview: $report"
    if [[ $report == *warning:* ]]; then sed -n '/warning:/p' <<<"$report" >&2; fi
  }

  source_unchanged() {
    [[ $(digest "$source") == "$source_hash" ]] || fail "source changed while checking"
  }
  cp -P -- "$source" "$tmp/input"
  [[ $(digest "$tmp/input") == "$source_hash" ]] || fail "source changed during copy"
  case $(panel_kind "$tmp/input") in
    strip) [[ -z $widget ]] || fail "--widget requires an OWL widget" ;;
    marked) ;;
    widget)
      [[ -n $widget ]] || fail "pass --widget to use a widget as a panel"
      { printf '%s\n' "$marker"; cat "$tmp/input"; } >"$tmp/panel"
      hash=$(digest "$tmp/panel")
      mv -T -- "$tmp/panel" "$tmp/input"
      ;;
    *) fail "expected an OWL strip or widget" ;;
  esac
  mv -T -- "$tmp/input" "$draft"
  verify "$draft"
  source_unchanged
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
  source_unchanged
  pending=
  printf '%s\n' "$target"
}

[ $# -ge 1 ] || usage
case $1 in
  icon) shift; custom_icon "$@"; exit $? ;;
  dock|now|combined) panel "$@"; exit $? ;;
  -h | --help | help) usage help ;;
  --version) set -- version ;;
esac
cmd=$1
shift
words=()
if [[ $cmd == android-widgets ]]; then
  case ${1-} in
    -h|--help|help) usage help ;;
    list|inspect|preview|apply|status) ;;
    *) usage ;;
  esac
  words=("$@")
  set --
fi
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
  android-widgets) [ $# -le 16 ] || usage ;;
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
