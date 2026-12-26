#!/bin/sh
# Makes core/src/main/resources/lora and the expected hashes of LoraConverterTest from Draw Things' own importer.
# Needs a Mac with Xcode, about 2 GB of space and 6 minutes. Run it again after changing REVISION.
#
#     tools/lora-tables/make.sh [folder for the sources, by default ~/.cache/droidthings-converter]
set -eu
REVISION=91469a894539da050a24529a6335a49cc5736d82
VERSIONS="z_image krea_2 cosmos2.5_2b cosmos2.5_2.9b flux1 flux2 flux2_9b flux2_4b qwen_image sdxl_base_v0.9 v1"
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
work=${1:-$HOME/.cache/droidthings-converter}

mkdir -p "$work/src" "$work/packages" "$work/compare"
cd "$work/src"
[ -d .git ] || git init -q
if [ "$(git rev-parse -q --verify HEAD || true)" != "$REVISION" ]; then
    git fetch -q --depth 1 https://github.com/drawthingsai/draw-things-community.git $REVISION
    git checkout -qf FETCH_HEAD
fi
python3 -I "$here/package.py" "$work/src" "$work/packages" "$here/Converter.swift"
swift build -c release --product lora-converter -Xswiftc -gnone --disable-index-store
converter=$work/src/.build/release/lora-converter

mkdir -p "$root/core/src/main/resources/lora"
for version in $VERSIONS; do
    "$converter" tables "$version" "$work/compare/$version.json"
    gzip -9nc "$work/compare/$version.json" > "$root/core/src/main/resources/lora/$version.json.gz"
done

# The test writes the files to convert, and fails as long as the hashes are not the new ones.
cd "$root"
LORA_COMPARE=$work/compare ./gradlew :core:test --rerun --tests '*LoraConverterTest*' || true
mkdir -p "$work/compare/swift"
for version in $VERSIONS; do
    "$converter" "$work/compare/$version.safetensors" "$work/compare/swift" "$version.swift.ckpt" "$version" > /dev/null
done
python3 -I "$here/digest.py" "$work/compare/swift" > core/src/test/resources/lora-expected.txt
./gradlew :core:test --rerun --tests '*LoraConverterTest*'
