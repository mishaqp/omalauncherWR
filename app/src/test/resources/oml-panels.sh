#!/bin/bash
set -euo pipefail
script=$(realpath -- "$1")
cd "$(mktemp -d "$PWD/oml-panels.XXXXXXXXXX")"
export HOME=$PWD
dir="$HOME/.config/omalauncher/widgets"
mkdir -p "$dir"/{.check,.preview,examples} "$HOME/bin"
export PATH="$HOME/bin:$PATH"
cat > "$HOME/bin/owl-check" <<'CHECK'
#!/bin/bash
set -eu
file=$1
name=${file##*/}
dir=${file%/*}
hash=$(sha256sum <"$file")
hash=${hash%% *}
grep -q '^strip "' "$file" || exit 1
case "$name" in
  oml-preview-*)
    if grep -q 'conflict' "$file"; then echo 'strip "edited"' > "$dir/oml-dock.owl"; fi
    if grep -q 'changed' "$file"; then echo 'strip "modified"' > "$file"; fi
    ;;
  *)
    if grep -q 'second-edit' "$file"; then echo 'strip "edited after install"' > "$file"; exit 1; fi
    if grep -q 'second-failure' "$file"; then exit 1; fi
    ;;
esac
if grep -q 'no-render' "$file"; then exit 0; fi
if grep -q 'stale' "$file"; then hash=incorrect; fi
printf 'sha256 %s\nresult ok\npreview-skipped %s the strip has no tile\nscreen %s 320x720\n' "$hash" "$hash" "$hash" >"$dir/.check/$name.txt"
printf '\211PNG\r\n\032\n%s' "$hash" >"$dir/.preview/$name.screen.png"
CHECK
chmod +x "$HOME/bin/owl-check"
run() { bash "$script" "$@"; }
reject() { if run "$@" >stdout 2>stderr; then echo "unexpected success: $*" >&2; exit 1; fi; test -s stderr; }
printf 'original\n' >"$dir/strip.owl"
for panel in dock now combined; do
  echo "strip \"$panel example\"" >"$dir/examples/oml-$panel.owl"
  run "$panel" --help | grep -q "usage: omalauncher $panel export"
  run "$panel" status >status
  grep -Fxq 'installed=none' status
  run "$panel" export >exported
  cmp "$dir/examples/oml-$panel.owl" exported
  echo "strip \"$panel customized\"" >"my file.owl"
  png=$(run "$panel" preview "my file.owl")
  test -s "$png"
  test ! -e "$dir/oml-$panel.owl"
  run "$panel" apply "my file.owl"
  cmp "my file.owl" "$dir/oml-$panel.owl"
  run "$panel" export --page 2 >exported
  cmp "my file.owl" exported
  run "$panel" apply --page 2 "$dir/examples/oml-$panel.owl"
  cmp "$dir/examples/oml-$panel.owl" "$dir/oml-$panel-p2.owl"
  run "$panel" export --page 2 >exported
  cmp "$dir/oml-$panel-p2.owl" exported
  run "$panel" reset --page 2
  test ! -e "$dir/oml-$panel-p2.owl"
  cmp "my file.owl" "$dir/oml-$panel.owl"
  run "$panel" reset
  test ! -e "$dir/oml-$panel.owl"
done
test "$(cat "$dir/strip.owl")" = original
for n in 0 007 -1 ../other 2147483648 42949672960000000000; do reject dock reset --page "$n"; done
reject dock reset --page 1 --page 2
reject now export extra
reject dock apply
reject dock apply /dev/null
reject dock apply --page
reject combined reset anything
dock="$dir/oml-dock.owl"
echo 'widget "legacy"' >"$dock"
reject dock reset
reject dock apply "my file.owl"
grep -Fxq 'widget "legacy"' "$dock"
unlink "$dock"
ln -s "strip.owl" "$dock"
reject dock apply "my file.owl"
reject dock reset
test -L "$dock"
unlink "$dock"
test "$(cat "$dir/strip.owl")" = original
echo 'strip "second-failure"' >candidate
reject dock apply candidate
test ! -e "$dock"
echo 'strip "existing"' >"$dock"
png=$(run dock preview)
cp "$png" intact
echo 'strip "no-render"' >candidate
reject dock preview candidate
cmp intact "$png"
for invalid in 'face "different kind"' 'strip "no-render"' 'strip "changed"' 'strip "stale"' 'strip "second-failure"'; do
  echo "$invalid" >candidate
  reject dock apply candidate
  test "$(cat "$dock")" = 'strip "existing"'
  cmp intact "$png"
done
echo 'strip "conflict"' >candidate
reject dock apply candidate
test "$(cat "$dock")" = 'strip "edited"'
echo 'strip "second-edit"' >candidate
reject dock apply candidate
test "$(cat "$dock")" = 'strip "edited after install"'
test -z "$(find "$dir" -name '*oml-preview-*' -print -quit)"
