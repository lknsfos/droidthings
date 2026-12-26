"""Cuts draw-things-community down to what the LoRA converter needs.

    package.py <checkout of draw-things-community> <folder for its packages> <our Converter.swift>

The whole package would fetch several GB, mostly the history of ccv. This writes a Package.swift with only the
importer, and gets the big packages at the one revision that is needed.
"""
import json
import pathlib
import re
import shutil
import subprocess
import sys

source, packages, converter = map(pathlib.Path, sys.argv[1:])
FLATBUFFERS = "c92e78a9f841a6110ec27180d68d1f7f2afda21d"  # as in the Package.swift of dflat
SMALL = {"swift-atomics", "swift-collections", "swift-numerics", "swift-fpzip-support", "swift-package-support-sentencepiece",
         "swift-protobuf", "swift-system"}


def git(folder, *command):
    subprocess.run(["git", "-C", folder, *command], check=True)


def original(name):
    return subprocess.run(["git", "-C", source, "show", f"HEAD:{name}"], check=True, capture_output=True, text=True).stdout


def fetch(name, url, revision):
    folder = packages / name
    if folder.exists():
        head = subprocess.run(["git", "-C", folder, "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip()
        if head == revision:
            return
        shutil.rmtree(folder)
    folder.mkdir(parents=True)
    git(folder, "init", "-q")
    git(folder, "fetch", "-q", "--depth", "1", url, revision)
    git(folder, "-c", "advice.detachedHead=false", "checkout", "-q", "FETCH_HEAD")


head, targets = original("Package.swift").split("  targets: [\n", 1)
blocks = {}
for block in re.findall(r"    \.(?:executableTarget|target)\(\n.*?\n    \)", targets, re.S):
    blocks.setdefault(re.search(r'name: "([^"]+)"', block)[1], block)

needed, products, todo = [], set(), ["ModelOp", "ModelZoo", "Diffusion"]
while todo:
    name = todo.pop()
    if name in needed:
        continue
    needed.append(name)
    found = re.search(r"dependencies: \[(.*?)\n?\s*\],\n\s+path", blocks[name], re.S)
    text = found[1] if found else ""
    products |= set(re.findall(r'package: "([^"]+)"', text))
    todo += re.findall(r'"([^"]+)"', re.sub(r"\.product\([^)]*\)", "", text))

lines = [f'.package(path: "{(packages / "flatbuffers").resolve()}")']
fetch("flatbuffers", "https://github.com/google/flatbuffers.git", FLATBUFFERS)
for package in re.findall(r"    (\.package\((?:[^()]|\([^)]*\))*\))", head):
    url = re.search(r'url: "([^"]+)"', package)
    name = url and url[1].rstrip("/").split("/")[-1].removesuffix(".git")
    if name not in products:
        continue
    revision = re.search(r'revision: "([0-9a-f]{40})"', package)
    if revision:
        fetch(name, url[1], revision[1])
        lines.append(f'.package(path: "{(packages / name).resolve()}")')
    else:
        lines.append(package)

(source / "Package.swift").write_text("""// swift-tools-version:5.9
import PackageDescription

let package = Package(
  name: "DrawThings",
  platforms: [.macOS(.v13)],
  products: [.executable(name: "lora-converter", targets: ["LoRAConverter"])],
  dependencies: [
    %s
  ],
  targets: [
%s,
    .executableTarget(
      name: "LoRAConverter",
      dependencies: ["Diffusion", "ModelOp", "ModelZoo", .product(name: "NNC", package: "s4nnc")],
      path: "Apps/LoRAConverter",
      exclude: ["BUILD"]
    ),
  ]
)
""" % (",\n    ".join(lines), ",\n".join(blocks[name] for name in needed)))
shutil.copy(converter, source / "Apps/LoRAConverter/Converter.swift")

resolved = json.loads(original("Package.resolved"))
resolved.pop("originHash", None)
resolved["pins"] = [pin for pin in resolved["pins"] if pin["identity"] in SMALL]
(source / "Package.resolved").write_text(json.dumps(resolved, indent=2))
