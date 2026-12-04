#!/usr/bin/env python3
import copy
import json
import runpy
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

WIRE = runpy.run_path(str(Path(__file__).resolve().parents[1] / "app/src/main/assets/kwgt-wire.py"))

FACE = '''face "Amber" {
  meta { owl: 14; page: -1 }
  Button { text: "On"; onTap: url("kwgt://global/etaowlt/1") }
  Button { text: "Off"; onTap: { url('kwgt://global/etaowlt/0') } }
  Button { text: "Link"; onTap: url("https://example.com") }
}
'''


class KwgtWireTest(unittest.TestCase):
    def test_only_the_two_owl_actions_and_required_version_are_replaced(self):
        edited = WIRE["face_with_signal"](FACE, "etaowlt")
        self.assertEqual(
            FACE.replace("owl: 14", "owl: 31")
            .replace('url("kwgt://global/etaowlt/1")', 'kwgtSignal("etaowlt", "1")')
            .replace("url('kwgt://global/etaowlt/0')", 'kwgtSignal("etaowlt", "0")'),
            edited,
        )
        self.assertEqual(edited, WIRE["face_with_signal"](edited, "etaowlt"))

    def test_no_guessing_if_the_off_button_or_meta_level_is_missing(self):
        with self.assertRaises(ValueError):
            WIRE["face_with_signal"](FACE.replace("etaowlt/0", "othertest/0"), "etaowlt")
        with self.assertRaises(ValueError):
            WIRE["face_with_signal"](FACE.replace("owl: 14;", ""), "etaowlt")

    def test_preset_keeps_everything_except_reads_of_the_previous_switch(self):
        source = {
            "preset_info": {"title": "Release receiver", "version": 13},
            "preset_root": {
                "globals_list": {"etaowlt": {"type": "SWITCH", "value": 0}},
                "internal_flows": [{"title": "Another flow"}],
                "viewgroup_items": [
                    {"internal_formulas": {"text_expression": "$br(kwgt, amber_release)$"}},
                    {"internal_formulas": {
                        "text_expression": '$if(gv(etaowlt)=1,"Вкл","Выкл")$',
                        "paint_color": '$if(gv(etaowlt)=1,"#FFEDBA40","#FF333333")$',
                    }},
                ],
            },
        }
        expected = copy.deepcopy(source)
        indicator = expected["preset_root"]["viewgroup_items"][1]["internal_formulas"]
        for field in indicator:
            indicator[field] = indicator[field].replace("gv(etaowlt)", 'if(br(omalauncher,etaowlt)="1",1,0)')
        edited = WIRE["preset_with_signal"](source, "etaowlt")
        self.assertEqual(expected, edited)
        self.assertNotEqual(source, edited)
        self.assertEqual(edited, WIRE["preset_with_signal"](edited, "etaowlt"))

    def test_rejects_an_unrelated_preset(self):
        with self.assertRaises(ValueError):
            WIRE["preset_with_signal"]({"preset_root": {"viewgroup_items": []}}, "etaowlt")

    def test_wire_updates_the_existing_id_once_and_reuses_the_backup(self):
        self.assertEqual(["check", "apply"], self.exercise_wire(compile_fails=False))

    def test_a_face_compile_failure_restores_the_original_and_never_applies(self):
        self.assertEqual(["check"], self.exercise_wire(compile_fails=True))

    def exercise_wire(self, compile_fails):
        token = "bfad5cc1-545d-403b-a1ec-d39c3493a20c"
        preset = {
            "preset_info": {"title": "Release receiver", "version": 13},
            "preset_root": {"globals_list": {"etaowlt": {"type": "SWITCH"}},
                            "viewgroup_items": [{"internal_formulas": {"text_expression": "$gv(etaowlt)$"}}]},
        }
        with tempfile.TemporaryDirectory() as work:
            home = Path(work)
            face = home / ".config/omalauncher/widgets/amber-face.owl"
            face.parent.mkdir(parents=True)
            face.write_text(FACE, encoding="utf-8")
            seed = home / "run" / f"omalauncher-kwgt-edit-{token}"
            draft = home / ".config/omalauncher/kwgt/drafts" / token
            recorded = []
            current = preset

            def bridge(action, *args):
                nonlocal current
                if action == "pages":
                    return {"pages": [{"face": "amber-face.owl", "kwgt": [{"id": 157}, {"id": 158}, {"id": 160}]}]}
                if action == "edit":
                    self.assertEqual(("160",), args)
                    seed.mkdir(parents=True)
                    (seed / "preset.json").write_text(json.dumps(current), encoding="utf-8")
                    (seed / "bitmaps").mkdir()
                    (seed / "bitmaps/asset.png").write_bytes(b"fixture")
                    return {"draftId": token, "draftDir": str(draft), "seedDir": str(seed), "face": "amber-face.owl"}
                self.assertEqual((token,), args)
                recorded.append(action)
                self.assertEqual(b"fixture", (draft / "bitmaps/asset.png").read_bytes())
                if action == "check":
                    return {"operation": "checked", "draftId": token}
                if action == "apply":
                    self.assertIn('kwgtSignal("etaowlt", "1")', face.read_text(encoding="utf-8"))
                    current = json.loads((draft / "preset.json").read_text(encoding="utf-8"))
                    return {"operation": "updated", "id": 160, "face": "amber-face.owl"}
                self.fail(f"unexpected call {action}")

            def owl_check(*words):
                self.assertEqual(("owl-check", str(face)), words)
                if compile_fails:
                    raise ValueError("fixture compile failure")
                return "compiles"

            with patch.object(Path, "home", return_value=home), patch.dict("os.environ", {"XDG_RUNTIME_DIR": str(home / "run")}), patch.dict(
                WIRE["wire"].__globals__, {"kwgt": bridge, "run": owl_check}
            ):
                if compile_fails:
                    with self.assertRaisesRegex(ValueError, "fixture compile failure"):
                        WIRE["wire"](160, face.name, "etaowlt")
                    self.assertEqual(FACE, face.read_text(encoding="utf-8"))
                    self.assertEqual(preset, current)
                else:
                    result = WIRE["wire"](160, face.name, "etaowlt")
                    self.assertFalse(result["tapVerified"])
                    self.assertTrue(result["receiverReady"])
                    again = WIRE["wire"](160, face.name, "etaowlt")
                    self.assertEqual(result["backup"], again["backup"])
                    self.assertEqual(FACE, (Path(result["backup"]) / "face.owl").read_text(encoding="utf-8"))
                    self.assertEqual(preset, json.loads((Path(result["backup"]) / "preset/preset.json").read_text()))
            return recorded


if __name__ == "__main__":
    unittest.main()
