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
if [[ $(head -n 1 "$file") == '// oml-panel-widget-v1' ]]; then
  grep -q '^widget "' "$file" || exit 1
  [[ $(grep -cFx '// oml-panel-widget-v1' "$file") == 1 ]] || exit 1
else
  grep -q '^strip "' "$file" || exit 1
fi
pause_check() {
  touch "$HOME/checking"
  for ((i=0; i<200; i++)); do
    [[ -e "$HOME/resume" ]] && return 0
    sleep 0.02
  done
  exit 1
}
case "$name" in
  oml-preview-*)
    echo "$name" > "$HOME/preview-name"
    if grep -q 'cancel-preview' "$file"; then pause_check; fi
    if grep -q 'conflict' "$file"; then echo 'strip "edited"' > "$dir/oml-dock.owl"; fi
    if grep -q 'changed' "$file"; then echo 'strip "modified"' > "$file"; fi
    if grep -q 'edit-input' "$file"; then echo 'widget "edited"' > "$HOME/input.owl"; fi
    ;;
  *)
    if grep -q 'cancel-installed' "$file"; then pause_check; fi
    if grep -q 'second-edit' "$file"; then echo 'strip "edited after install"' > "$file"; exit 1; fi
    if grep -q 'second-failure' "$file"; then exit 1; fi
    if grep -q 'edit-after-install' "$file"; then echo 'widget "edited"' > "$HOME/input.owl"; fi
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
marker='// oml-panel-widget-v1'
printf '/* widget example */\nwidget "clock" { }' >"clock source.owl"
cp "clock source.owl" unmarked
{ printf '%s\n' "$marker"; cat unmarked; } >marked
marked_hash=$(sha256sum <marked)
for panel in dock now combined; do
  target="$dir/oml-$panel-p1.owl"
  run "$panel" --help | grep -q -- --widget
  reject "$panel" preview "clock source.owl" --page 1
  reject "$panel" apply "clock source.owl" --page 1
  png=$(run "$panel" preview "clock source.owl" --page 1 --widget)
  grep -aqF "${marked_hash%% *}" "$png"
  test ! -e "$target"
  run "$panel" apply "clock source.owl" --page 1 --widget
  cmp "$target" marked
  cmp "clock source.owl" unmarked
  run "$panel" export --page 1 >exported
  cmp exported marked
  run "$panel" preview --page 1
  run "$panel" preview exported --page 1
  run "$panel" apply exported --page 1
  run "$panel" apply --widget --page 1 exported
  cmp "$target" marked
  run "$panel" apply "my file.owl" --page 1
  cmp "$target" "my file.owl"
  run "$panel" apply exported --page 1
  run "$panel" reset --page 1
  test ! -e "$target"
  test ! -e "$dir/oml-$panel.owl"
done
reject dock status --widget
reject dock export --widget
reject dock reset --widget
reject dock preview --widget
reject dock apply --widget --widget unmarked
reject dock apply --widget "my file.owl"
reject dock apply --widget /dev/null
for n in 0 007 -1 ../other 2147483648 42949672960000000000; do reject dock reset --page "$n"; done
reject dock reset --page 1 --page 2
reject now export extra
reject dock apply
reject dock apply /dev/null
reject dock apply --page
reject combined reset anything
dock="$dir/oml-dock.owl"
for header in '' "// moved"$'\n'"$marker" "$marker extra" " $marker" "$marker"$'\r'; do
  printf '%swidget "legacy"\n' "${header:+$header$'\n'}" >"$dock"
  cp "$dock" untouched
  reject dock reset
  reject dock apply "my file.owl"
  reject dock apply --widget unmarked
  reject dock apply marked
  cmp untouched "$dock"
done
unlink "$dock"
ln -s "strip.owl" "$dock"
reject dock apply "my file.owl"
reject dock reset
test -L "$dock"
unlink "$dock"
test "$(cat "$dir/strip.owl")" = original
run dock apply --widget unmarked
for error in stale no-render changed second-failure edit-input edit-after-install; do
  echo "widget \"$error\"" >input.owl
  reject dock apply --widget input.owl
  cmp "$dock" marked
done
grep -Fxq 'widget "edited"' input.owl
run dock reset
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
for step in preview installed; do
  rm -f checking resume
  echo "strip \"cancel-$step\"" >candidate
  bash "$script" dock apply candidate >stdout 2>stderr &
  pid=$!
  for ((i=0; i<200; i++)); do
    [[ -e checking ]] && break
    sleep 0.02
  done
  test -e checking
  kill -TERM "$pid"
  touch resume
  rc=0
  wait "$pid" || rc=$?
  test "$rc" -eq 143
  flock -w 5 "$dir" true
  test "$(cat "$dock")" = 'strip "edited after install"'
done
printf '// heading\n /* a\n comment */ /**/ // another\nstrip "custom"\n' >candidate
run dock apply candidate
run dock apply "my file.owl"
cmp "$dock" "my file.owl"
run dock apply candidate
run dock reset
test ! -e "$dock"
echo '/* header */ strip "custom"' >"$dock"
run dock reset
test ! -e "$dock"
mv "$dir/.preview/oml-now.candidate.png" saved-now.png
mkdir "$dir/.preview/oml-now.candidate.png"
reject now preview candidate
if grep -q 'unbound variable' stderr; then exit 1; fi
for header in '/* strip "fake" */ widget "original"' '/* unfinished' '/* header */ stripExtra "original"' \
  "$marker"$'\nface "different kind"' "$marker"$'\nwidgetExtra "original"'; do
  echo "$header" >"$dock"
  reject dock reset
  reject dock apply candidate
  test "$(cat "$dock")" = "$header"
done
grep -Eq '^oml-preview-now-omltmp-[a-zA-Z0-9]{10}\.owl$' preview-name
test -z "$(find "$dir" -name '.oml-stage.*' -print -quit)"
test -z "$(find "$dir" -name '*oml-preview-*' -print -quit)"
