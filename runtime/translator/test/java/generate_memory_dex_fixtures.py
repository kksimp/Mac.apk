"""Generate small synthetic DEX fixtures using only the Python standard library."""
import hashlib
import json
from pathlib import Path
import struct
import sys
import zlib


def uleb(value):
    result = bytearray()
    while value >= 128:
        result.append((value & 127) | 128)
        value >>= 7
    result.append(value)
    return bytes(result)


def make_dex(class_name, interface=False, target=None, placeholder=False):
    owner = "L" + class_name + ";"
    descriptors = {"I", owner, "Ljava/lang/Object;"}
    if target:
        descriptors.add("L" + target + ";")
    strings = sorted(descriptors | {"value"})
    types = sorted(descriptors, key=strings.index)
    owners = sorted({owner} | ({"L" + target + ";"} if target else set()), key=types.index)
    string_off = 112
    type_off = string_off + len(strings) * 4
    proto_off = type_off + len(types) * 4
    method_off = proto_off + 12
    class_off = method_off + len(owners) * 8
    data_off = class_off + 32
    data = bytearray(data_off)
    string_offsets = []
    for text in strings:
        string_offsets.append(len(data))
        data += uleb(len(text)) + text.encode("utf-8") + b"\0"
    class_data_off = len(data)
    code_off = (class_data_off + 8 + 3) & ~3
    while True:
        class_data = b"\0\0\1\0" + uleb(owners.index(owner)) + uleb(9) + uleb(code_off)
        adjusted = (class_data_off + len(class_data) + 3) & ~3
        if adjusted == code_off:
            break
        code_off = adjusted
    data += class_data
    data += b"\0" * (code_off - len(data))
    if placeholder:
        instructions = [0, 0, 0]
    elif target:
        instructions = [0x0071, owners.index("L" + target + ";"), 0, 0x000a, 0x000f]
    else:
        instructions = [0x0013, 42, 0x000f]
    data += struct.pack("<HHHHII", 1, 0, 0, 0, 0, len(instructions))
    data += struct.pack("<" + "H" * len(instructions), *instructions)
    data += b"\0" * (-len(data) % 4)
    map_off = len(data)
    entries = [(0, 1, 0), (1, len(strings), string_off), (2, len(types), type_off),
               (3, 1, proto_off), (5, len(owners), method_off), (6, 1, class_off),
               (0x2002, len(strings), data_off), (0x2000, 1, class_data_off),
               (0x2001, 1, code_off), (0x1000, 1, map_off)]
    data += struct.pack("<I", len(entries))
    for kind, count, offset in entries:
        data += struct.pack("<HHII", kind, 0, count, offset)
    data[:8] = b"dex\n035\0"
    struct.pack_into("<20I", data, 32, len(data), 112, 0x12345678, 0, 0, map_off,
                     len(strings), string_off, len(types), type_off, 1, proto_off,
                     0, 0, len(owners), method_off, 1, class_off, len(data) - data_off, data_off)
    for i, offset in enumerate(string_offsets):
        struct.pack_into("<I", data, string_off + i * 4, offset)
    for i, descriptor in enumerate(types):
        struct.pack_into("<I", data, type_off + i * 4, strings.index(descriptor))
    struct.pack_into("<III", data, proto_off, strings.index("I"), types.index("I"), 0)
    for i, descriptor in enumerate(owners):
        struct.pack_into("<HHI", data, method_off + i * 8, types.index(descriptor), 0, strings.index("value"))
    struct.pack_into("<8I", data, class_off, types.index(owner), 0x601 if interface else 1,
                     types.index("Ljava/lang/Object;"), 0, 0xffffffff, 0, class_data_off, 0)
    data[12:32] = hashlib.sha1(data[32:]).digest()
    struct.pack_into("<I", data, 8, zlib.adler32(data[12:]) & 0xffffffff)
    return data, code_off + 16


output = Path(sys.argv[1])
output.mkdir(parents=True, exist_ok=True)
metadata = {}
for filename, options in [
    ("mutable.dex", dict(class_name="fixture/MutableDex", placeholder=True)),
    ("provider.dex", dict(class_name="fixture/Provider", interface=True)),
    ("caller.dex", dict(class_name="fixture/Caller", target="fixture/Provider")),
]:
    image, instruction_offset = make_dex(**options)
    (output / filename).write_bytes(image)
    metadata[filename] = {"bytes": len(image), "instruction_offset": instruction_offset}
(output / "fixtures.json").write_text(json.dumps(metadata, indent=2) + "\n")
print(json.dumps(metadata))
