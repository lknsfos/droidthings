#!/usr/bin/env bash
# Makes the desktop packages for Linux and Windows (x64), both on Linux, into desktop/build/packages.
#
# Needs JDK 17+ for Gradle, and: curl unzip fakeroot dpkg-deb zip makensis (nsis), pip install lief.
# jpackage can't make Windows packages on Linux. So the Windows folder is put together here in the
# same layout, with the Windows Java runtime and the launcher that jpackage itself would use.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$(sed -n 's/^appVersion=//p' gradle.properties)
jdk=21.0.13.1+2
main=biz.qbsystems.droidthings.MainKt
modules=java.desktop,java.logging,java.management,java.naming,jdk.crypto.ec,jdk.localedata,jdk.unsupported
jdks=${JDK_CACHE:-$HOME/.cache/droidthings-jdk}
out=$PWD/desktop/build/packages
work=$PWD/desktop/build/package-work

fetch() { # system, archive type
    [ -d "$jdks/$1/jdk-$jdk" ] && return
    local name="OpenJDK21U-jdk_x64_$1_hotspot_${jdk/+/_}.$2"
    local url="https://github.com/adoptium/temurin21-binaries/releases/download/jdk-${jdk/+/%2B}/$name"
    mkdir -p "$jdks/$1"
    curl -fsSL -o "$jdks/$name" "$url"
    curl -fsSL -o "$jdks/$name.sha256.txt" "$url.sha256.txt"
    (cd "$jdks" && sha256sum -c "$name.sha256.txt")
    if [ "$2" = zip ]; then unzip -q "$jdks/$name" -d "$jdks/$1"; else tar xzf "$jdks/$name" -C "$jdks/$1"; fi
}
fetch linux tar.gz
fetch windows zip
java=$jdks/linux/jdk-$jdk
windows=$jdks/windows/jdk-$jdk

./gradlew -q :desktop:linuxLibs :desktop:windowsLibs
rm -rf "$work" "$out"
mkdir -p "$work" "$out"

link() { # jmods, extra modules, target
    "$java/bin/jlink" --module-path "$1" --add-modules "$modules$2" --include-locales=en,ru,he,de,fr,es \
        --strip-debug --no-header-files --no-man-pages --compress zip-6 --output "$3"
}

echo "Linux"
link "$java/jmods" "" "$work/runtime-linux"
"$java/bin/jpackage" --type app-image --name DroidThings --app-version "$version" --dest "$work/linux" \
    --input desktop/build/libs-linux --main-jar desktop.jar --main-class "$main" \
    --runtime-image "$work/runtime-linux" --icon desktop/src/main/resources/icon.png
tar czf "$out/DroidThings-$version-linux-x64.tar.gz" -C "$work/linux" DroidThings
# jpackage's own .deb names libraries that only the newest Ubuntu has, and its menu entry can fail to install.
deb=$work/deb
mkdir -p "$deb/DEBIAN" "$deb/opt" "$deb/usr/bin" "$deb/usr/share/applications" "$deb/usr/share/icons/hicolor/512x512/apps"
cp -r "$work/linux/DroidThings" "$deb/opt/droidthings"
ln -s /opt/droidthings/bin/DroidThings "$deb/usr/bin/droidthings"
cp desktop/packaging/linux/droidthings.desktop "$deb/usr/share/applications/"
cp desktop/src/main/resources/icon.png "$deb/usr/share/icons/hicolor/512x512/apps/droidthings.png"
cat > "$deb/DEBIAN/control" <<END
Package: droidthings
Version: $version
Architecture: amd64
Maintainer: DroidThings <droidthings@localhost>
Section: graphics
Priority: optional
Installed-Size: $(du -sk "$deb/opt" | cut -f1)
Depends: libc6 (>= 2.31), libx11-6, libxext6, libxi6, libxrender1, libxtst6, libfontconfig1, libgl1, libasound2t64 | libasound2
Description: Remote control for Draw Things on a Mac
END
chmod -R u=rwX,go=rX "$deb"
fakeroot dpkg-deb --build -Zxz "$deb" "$out/DroidThings-$version-linux-x64.deb" > /dev/null

echo "Windows"
app=$work/windows/DroidThings
mkdir -p "$app/app"
link "$windows/jmods" ",jdk.accessibility" "$app/runtime"
cp desktop/build/libs-windows/*.jar "$app/app/"
"$java/bin/jmod" extract --dir "$work/jpackage" "$windows/jmods/jdk.jpackage.jmod"
python3 tools/windows_launcher.py "$work/jpackage/classes/jdk/jpackage/internal/resources/jpackageapplauncherw.exe" \
    desktop/packaging/DroidThings.ico "$app/DroidThings.exe"
{
    printf '[Application]\r\n'
    for jar in "$app"/app/*.jar; do printf 'app.classpath=$APPDIR\\%s\r\n' "$(basename "$jar")"; done
    printf 'app.mainclass=%s\r\n\r\n[JavaOptions]\r\njava-options=-Djpackage.app-version=%s\r\n' "$main" "$version"
} > "$app/app/DroidThings.cfg"
(cd "$work/windows" && zip -qr "$out/DroidThings-$version-windows-x64-portable.zip" DroidThings)
makensis -V2 -DVERSION="$version" -DSOURCE="$app" -DICON="$PWD/desktop/packaging/DroidThings.ico" \
    -DOUTPUT="$out/DroidThings-$version-windows-x64-setup.exe" desktop/packaging/windows.nsi
ls -lh "$out"
