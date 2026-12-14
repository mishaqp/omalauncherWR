#!/bin/bash
set -euo pipefail
export HOME=$(mktemp -d "$PWD/oml-icons.XXXXXXXXXX")
dir="$HOME/.config/omalauncher/widgets"
mkdir -p "$dir"
cd "$HOME"
icon() { bash "$1" icon "${@:2}"; }
script=$1
bad() {
  if icon "$script" "$@" >/dev/null 2>&1; then echo "unexpectedly accepted $*"; exit 1; fi
}
echo 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=' | base64 -d > "new icon.png"
bad set '../oops' 'new icon.png'
bad set 'org..chat' 'new icon.png'
bad set 'org/chat' 'new icon.png'
bad set 'org.chat' 'nonexistent.png'
mkdir outer
ln -s "$HOME/outer" "$dir/assets"
bad set org.chat 'new icon.png'
test ! -e outer/oml-icons
unlink "$dir/assets"
icon "$script" set org.chat "new icon.png"
test "$(icon "$script" list)" = org.chat
target="$dir/assets/oml-icons/org.chat.png"
cmp "new icon.png" "$target"
icon "$script" export org.chat > copy.png
cmp copy.png "$target"
echo 'some other file' > invalid.png
bad set org.chat invalid.png
{ head -c 33 copy.png; head -c 20 /dev/zero; tail -c 12 copy.png; } > empty.png
bad set org.chat empty.png
cmp copy.png "$target"
cp copy.png corrupt.png
printf '\x01' | dd of=corrupt.png bs=1 seek=46 conv=notrunc status=none
bad set org.chat corrupt.png
cmp copy.png "$target"
echo 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAABElEQVR4nGNgs8N33AAAAAl0RVh0a2V5AHZhbHVlBL4ChAAAAAZJREFUAAAAAgABRHX9OAAAAABJRU5ErkJggg==' | base64 -d > split.png
bad set org.chat split.png
echo 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAAA3h4eHhhYmMI1nUzAAAACklEQVR4nGNgAAAAAgABSK+kcQAAAABJRU5ErkJggg==' | base64 -d > badname.png
bad set org.chat badname.png
echo 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAAAyESAANhYmNiaHn4AAAACklEQVR4nGNgAAAAAgABSK+kcQAAAABJRU5ErkJggg==' | base64 -d > badbytes.png
bad set org.chat badbytes.png
echo 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABAQMAAAAl21bKAAAACVBMVEUiIiIiIiIiIiJ+UCTdAAAACklEQVR4nGNgAAAAAgABSK+kcQAAAABJRU5ErkJggg==' | base64 -d > badpalettenum.png
bad set org.chat badpalettenum.png
echo 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAAE0lEQVR4nGNgAAAAAgABZXh0cmFkYXRhYldldgAAAABJRU5ErkJggg==' | base64 -d > badzstream.png
bad set org.chat badzstream.png
cmp copy.png "$target"
echo 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAMAAAAoyzS7AAAAA1BMVEURVSKoMhxoAAAACklEQVR4nGMwBgAANQA0yrSZ7QAAAABJRU5ErkJggg==' | base64 -d > index.png
bad set org.chat index.png
cmp copy.png "$target"
cp copy.png unbounded.png
printf '\x00\x00\x08\x01' | dd of=unbounded.png bs=1 seek=16 conv=notrunc status=none
bad set org.chat unbounded.png
truncate -s 2097153 unbounded.png
bad set org.chat unbounded.png
cmp copy.png "$target"
icon "$script" reset org.chat
test ! -e "$target"
icon "$script" reset org.chat
test -z "$(icon "$script" list)"
ln -s "$HOME/copy.png" "$target"
bad export org.chat
bad set org.chat "new icon.png"
bad reset org.chat
cmp copy.png "new icon.png"
