#!/usr/bin/env python3
import copy
import fcntl
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
from pathlib import Path


def face_with_signal(source, key):
    quoted = re.escape(key)
    pattern = re.compile(
        r"""(?P<old>\burl\s*\(\s*(?P<quote>["'])kwgt://global/"""
        + quoted + r"""/(?P<old_value>[01])(?P=quote)\s*\))"""
        + r"""|(?P<new>\bkwgtSignal\s*\(\s*["']""" + quoted
        + r"""["']\s*,\s*["'](?P<new_value>[01])["']\s*\))"""
        + r"""|//[^\n]*|"(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'"""
    )
    old, new = [], []

    def replace(match):
        if match["old"] is not None:
            old.append(match["old_value"])
            return f'kwgtSignal("{key}", "{match["old_value"]}")'
        if match["new"] is not None:
            new.append(match["new_value"])
        return match[0]

    changed = pattern.sub(replace, source)
    if not ((sorted(old) == ["0", "1"] and not new) or (sorted(new) == ["0", "1"] and not old)):
        raise ValueError(f"{key} must have exactly one ON and one OFF action in the OWL face")
    meta = list(re.finditer(r"\bmeta\s*\{[^{}]*?\bowl\s*:\s*(\d+)\b[^{}]*\}", changed))
    if len(meta) != 1:
        raise ValueError("the OWL face must declare one explicit language level in its meta block")
    start, end = meta[0].span(1)
    return changed[:start] + str(max(31, int(meta[0][1]))) + changed[end:]


def preset_with_signal(preset, key):
    result = copy.deepcopy(preset)
    root = result["preset_root"]
    if key not in root.get("globals_list", {}):
        raise ValueError(f"the targeted KWGT preset has no {key} switch")
    reference = re.compile(r"""(?<![\w.])gv\(\s*["']?""" + re.escape(key) + r"""["']?\s*\)""")
    converted = f'if(br(omalauncher,{key})="1",1,0)'
    replacements = 0
    ready = False

    def visit(layer):
        nonlocal replacements, ready
        formulas = layer.get("internal_formulas", {})
        for field, formula in formulas.items():
            if not isinstance(formula, str):
                continue
            ready = ready or converted in formula
            formulas[field], count = reference.subn(converted, formula)
            replacements += count
        for child in layer.get("viewgroup_items", []):
            visit(child)

    visit(root)
    if not replacements and not ready:
        raise ValueError(f"the targeted KWGT preset has no layer formula reading gv({key})")
    return result


def run(*words):
    result = subprocess.run(words, check=False, capture_output=True, text=True)
    if result.returncode:
        raise ValueError(result.stderr.strip() or result.stdout.strip() or f"{words[0]} exited {result.returncode}")
    return result.stdout


def kwgt(*words):
    return json.loads(run("omalauncher", "kwgt", *words))


def placed(widget_id, face):
    return sum(
        w.get("id") == widget_id
        for page in kwgt("pages")["pages"] if page.get("face") == face
        for w in page["kwgt"]
    ) == 1


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write_face(path, source):
    with tempfile.NamedTemporaryFile(dir=path.parent, prefix=".kwgt-wire-", delete=False) as stream:
        staging = Path(stream.name)
    try:
        staging.write_text(source, encoding="utf-8")
        staging.chmod(stat.S_IMODE(path.stat().st_mode))
        staging.replace(path)
    finally:
        staging.unlink(missing_ok=True)


def wire(widget_id, face, key):
    config = Path.home() / ".config/omalauncher"
    source = config / "widgets" / face
    if source.is_symlink() or not source.is_file() or not placed(widget_id, face):
        raise ValueError("the selected face and KWGT ID are not together on this launcher screen")
    before_face = source.read_text(encoding="utf-8")
    after_face = face_with_signal(before_face, key)
    edit = kwgt("edit", str(widget_id))
    token = edit["draftId"]
    if not re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}", token) or edit.get("face") != face:
        raise ValueError("the launcher returned an edit for a different face or an invalid draft ID")
    draft = config / "kwgt/drafts" / token
    runtime = Path(os.environ.get("XDG_RUNTIME_DIR", "/run/user/0"))
    seed = runtime / f"omalauncher-kwgt-edit-{token}"
    if str(draft) != edit.get("draftDir") or str(seed) != edit.get("seedDir") or not seed.is_dir() or seed.is_symlink():
        raise ValueError("the launcher did not return the expected draft and seed paths")
    try:
        before_preset = read_json(seed / "preset.json")
        after_preset = preset_with_signal(before_preset, key)
        store = Path.home() / ".local/state/omalauncher/kwgt-wire"
        store.mkdir(parents=True, exist_ok=True)
        saved = store / f"{widget_id}-{face}-{key}"
        if saved.is_symlink():
            raise ValueError("the backup must be a regular directory")
        if not saved.exists():
            with tempfile.TemporaryDirectory(prefix=".prepare-", dir=store) as work:
                acquisition = Path(work) / "backup"
                acquisition.mkdir()
                (acquisition / "face.owl").write_text(before_face, encoding="utf-8")
                shutil.copytree(seed, acquisition / "preset")
                acquisition.rename(saved)
        saved_face = (saved / "face.owl").read_text(encoding="utf-8")
        saved_preset = read_json(saved / "preset/preset.json")
        if before_face not in (saved_face, face_with_signal(saved_face, key)) or before_preset not in (
            saved_preset, preset_with_signal(saved_preset, key)
        ):
            raise ValueError(f"the face or preset changed since the saved migration at {saved}")
        if before_preset != after_preset:
            shutil.copytree(seed, draft, dirs_exist_ok=True)
            (draft / "preset.json").write_text(json.dumps(after_preset, ensure_ascii=False), encoding="utf-8")
            check = kwgt("check", token)
            if check.get("operation") != "checked" or check.get("draftId") != token:
                raise ValueError("the launcher did not validate the receiver draft")
        if not placed(widget_id, face) or source.is_symlink() or source.read_text(encoding="utf-8") != before_face:
            raise ValueError(f"the face or placement changed while preparing the link; preserved backup at {saved}")
        if before_face != after_face:
            write_face(source, after_face)
        try:
            run("owl-check", str(source))
        except ValueError:
            if before_face != after_face and source.read_text(encoding="utf-8") == after_face:
                write_face(source, before_face)
            raise
        if before_preset != after_preset:
            updated = kwgt("apply", token)
            if updated.get("operation") != "updated" or updated.get("id") != widget_id or updated.get("face") != face:
                raise ValueError(f"the launcher did not confirm the same receiver; preserved backup at {saved}")
        return {"id": widget_id, "face": face, "signal": key, "compiled": True, "receiverReady": True, "tapVerified": False, "backup": str(saved)}
    finally:
        shutil.rmtree(seed)


def main(args):
    if len(args) != 3 or not re.fullmatch(r"[1-9][0-9]{0,9}", args[0]) or not re.fullmatch(
        r"[A-Za-z0-9][A-Za-z0-9_.-]{0,80}\.owl", args[1]
    ) or not re.fullmatch(r"[a-z][a-z0-9_]{0,31}", args[2]):
        raise ValueError("usage: omalauncher-kwgt-wire <existing-kwgt-id> <face.owl> <signal-name>")
    os.umask(0o077)
    state = Path.home() / ".local/state/omalauncher/kwgt-wire"
    state.mkdir(parents=True, exist_ok=True)
    with (state / ".lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        print(json.dumps(wire(int(args[0]), args[1], args[2]), ensure_ascii=False))


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except (ValueError, KeyError, OSError) as exc:
        sys.exit(f"omalauncher-kwgt-wire: {exc}")
