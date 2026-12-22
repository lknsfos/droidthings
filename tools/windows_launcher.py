"""Puts the app's icon into the Windows launcher: windows_launcher.py <launcher.exe> <icon.ico> <output.exe>"""
import struct
import sys

import lief

source, icon, output = sys.argv[1:]
binary = lief.PE.parse(source)
data = open(icon, "rb").read()
images = [struct.unpack_from("<BBBBHHII", data, 6 + 16 * i) for i in range(struct.unpack_from("<H", data, 4)[0])]

ICON, GROUP, LANGUAGE = 3, 14, 1033


def directory(ident):
    node = lief.PE.ResourceDirectory()
    node.id = ident
    return node


def leaf(ident, content):
    """The resource tree is type / name / language."""
    name = directory(ident)
    item = lief.PE.ResourceData()
    item.id = LANGUAGE
    item.content = bytes(content)
    name.add_child(item)
    return name


root = binary.resources
for node in list(root.childs):
    if node.id in (ICON, GROUP):
        root.delete_child(node)

icons, groups = directory(ICON), directory(GROUP)
header = struct.pack("<HHH", 0, 1, len(images))
for number, (width, height, colors, zero, planes, bits, size, offset) in enumerate(images, 1):
    icons.add_child(leaf(number, data[offset:offset + size]))
    header += struct.pack("<BBBBHHIH", width, height, colors, zero, planes or 1, bits, size, number)
groups.add_child(leaf(1, header))
root.add_child(icons)
root.add_child(groups)

config = lief.PE.Builder.config_t()
config.resources = True
binary.write(output, config)
