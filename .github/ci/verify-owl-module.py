import re
import runpy
import subprocess
import sys
from pathlib import Path
from zipfile import ZipFile

ENTRY = "com.wangzan101.mika.stockarch.host.StockArchEntry"
VECTOR_ENTRY = "com.wangzan101.mika.stockarch.host.VectorStockEntry"
BROKER = "com.wangzan101.mika.stockarch.StockArchBrokerService"


def manifest_elements(xml):
    elements = []
    for line in xml.splitlines():
        element = re.match(r"^\s*E: (\S+)", line)
        attr = re.match(r"^\s*A: (?:.*:|)([^:(\s]+)\([^)]*\)=(.*)$", line)
        if element:
            elements.append((element[1], {}))
        elif elements and attr:
            elements[-1][1][attr[1]] = attr[2].split(" (Raw: ", 1)[0]
    return elements


def resource(resources, name):
    result = re.search(rf"^    resource (0x[0-9a-f]+) {re.escape(name)}\s*\n((?:^      .*\n|^        .*\n)+)", resources, re.M)
    assert result is not None, f"resource missing: {name}"
    return result[1], [line.strip() for line in result[2].splitlines()]


def verify_manifest(xml, resources):
    elements = manifest_elements(xml)
    app, = [attrs for name, attrs in elements if name == "application"]
    meta = {attrs.get("name"): attrs for name, attrs in elements if name == "meta-data"}
    broker, = [attrs for name, attrs in elements if name == "service" and attrs.get("name") == f'"{BROKER}"']
    label_id, label = resource(resources, "string/oml_arch_app_name")
    scope_id, scope = resource(resources, "array/owl_stock_module_scope")
    assert app.get("label") == "@" + label_id and label == ['() "owl"'], (app, label)
    assert meta['"xposedmodule"'].get("value") == "true"
    assert meta['"xposedminversion"'].get("value") == "82"
    assert meta['"xposedscope"'].get("resource") == "@" + scope_id
    assert scope == ["() (array) size=1", '["dev.omalauncher"]'], scope
    assert broker.get("exported") == "true", broker
    widget, = [attrs for name, attrs in elements if name == "activity" and attrs.get("name") == '"com.wangzan101.mika.stockarch.WidgetDraftActivity"']
    assert widget.get("exported") == "true", widget
    assert any(name == "package" and attrs.get("name") == '"dev.omalauncher"' for name, attrs in elements)


def main(apk, aapt2):
    previous = Path(__file__).with_name("verify-mika-lite-apk.py")
    definitions = runpy.run_path(str(previous))["definitions"]
    with ZipFile(apk) as archive:
        assert archive.read("assets/xposed_init").decode().splitlines() == [ENTRY]
        metadata = "META-INF/xposed/"
        assert archive.read(metadata + "scope.list").decode().splitlines() == ["dev.omalauncher"]
        assert archive.read(metadata + "java_init.list").decode().splitlines() == [VECTOR_ENTRY]
        properties = dict(line.split("=", 1) for line in archive.read(metadata + "module.prop").decode().splitlines())
        assert properties == dict(minApiVersion="102", targetApiVersion="102", staticScope="true", autoHotReload="true"), properties
        optional_api = [n for n in definitions if n.startswith((b"Lde/robv/android/xposed/", b"Lio/github/libxposed/api/"))]
        assert not optional_api, "Xposed API must be supplied by LSPosed, not included in owl"
        expected = {b"L" + name.replace(".", "/").encode() + b";" for name in (ENTRY, VECTOR_ENTRY, BROKER, "com.wangzan101.mika.stockarch.WidgetDraftActivity", "com.wangzan101.mika.stockarch.files.ArchRecoveryMain")}
        assert expected <= definitions, expected - definitions
    dump_xml = subprocess.check_output([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk], text=True)
    dump_res = subprocess.check_output([aapt2, "dump", "resources", apk], text=True)
    verify_manifest(dump_xml, dump_res)
    print("Verified owl label, Binder broker, legacy and Vector API 102 entries, opt-in hot reload, and scope restricted to the stock launcher")


if __name__ == "__main__":
    main(*sys.argv[1:])
