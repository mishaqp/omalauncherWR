import re
import struct
import sys
from zipfile import ZipFile

MIKA = b"Lcom/wangzan101/mika/"
FORBIDDEN = {
    b"shell/HelperMain", b"shell/ScreenInspectMain", b"cap/phone/shell/HelperProcess",
    b"cap/phone/shell/ShellService", b"cap/phone/shell/ShizukuShellUserService",
    b"cap/phone/shell/ScreenInspect", b"cap/phone/a11y/AndroidScreen",
    b"cap/phone/a11y/ScreenAccessibility", b"cap/phone/display/AgentDisplay",
    b"device/AndroidDeviceAccess", b"task/TaskService", b"task/TriggerRuntime",
}
FORBIDDEN_PREFIXES = (b"Lcom/google/mlkit/", b"Lcom/google/android/gms/internal/mlkit_", b"Lcom/k2fsa/sherpa/", b"Lai/onnxruntime/")
REQUIRED = {MIKA + b"oml/OmlDeviceInfoService;", b"Lrikka/shizuku/ShizukuProvider;"}


def classes(data):
    assert data.startswith(b"dex\n"), "not a standard DEX"
    read_u32 = struct.Struct("<I").unpack_from

    def integer(offset):
        return read_u32(data, offset)[0]

    string_ids = integer(0x3C)
    type_ids = integer(0x44)
    class_defs = integer(0x64)
    for pos in range(integer(0x60)):
        class_type = integer(class_defs + pos * 32)
        string_index = integer(type_ids + class_type * 4)
        offset = integer(string_ids + string_index * 4)
        while data[offset] & 0x80:
            offset += 1
        end = data.index(b"\0", offset + 1)
        yield data[offset + 1:end]


with ZipFile(sys.argv[1]) as apk:
    paths = apk.namelist()
    assert len(set(paths)) == len(paths), "duplicate APK entries"
    unwanted = [p for p in paths if re.search(
        r"ml[-_]?kit|sherpa[-_]?onnx|onnxruntime|(?:^|/)(?:rootfs\.tar\.xz|libproot[^/]*\.so|libmikarun\.so)$", p, re.I,
    )]
    assert not unwanted, unwanted
    native_arches = {p.split('/')[1] for p in paths if re.fullmatch(r"lib/[^/]+/[^/]+\.so", p)}
    assert native_arches <= {"arm64-v8a"}, native_arches
    dex = [p for p in paths if re.fullmatch(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex", p)]
    assert "classes.dex" in dex, "missing primary DEX"
    definitions = {name for p in dex for name in classes(apk.read(p))}
    assert REQUIRED <= definitions, REQUIRED - definitions
    legacy = {name for name in definitions if name.startswith(FORBIDDEN_PREFIXES) or (
        name.startswith(MIKA) and name[len(MIKA):-1].split(b"$", 1)[0] in FORBIDDEN
    )}
    assert not legacy, legacy
    print(f"Verified {len(definitions)} DEX class declarations, manual Shizuku preserved, no legacy control or OCR/dictation payload")
