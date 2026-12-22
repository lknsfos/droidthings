#!/usr/bin/env bash
# Makes the desktop packages for Linux and Windows (x64), both on Linux, into desktop/build/packages.
# On a Mac, use tools/package_on_mac.sh, which runs this in Docker.
#
# Needs JDK 17+ for Gradle, and: curl unzip fakeroot dpkg-deb zip makensis (nsis), pip install lief.
# jpackage can't make Windows packages on Linux. So the Windows folder is put together here in the
# same layout, with the Windows Java runtime and the launcher that jpackage itself would use.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$(sed -n 's/^appVersion=//p' gradle.properties)
jdk=21.0.13.1+2
# Linux gets JetBrains' Java, the only one that can draw to Wayland.
jbr=jbrsdk-25.0.5.1-linux-x64-b635.117
main=biz.qbsystems.droidthings.MainKt
modules=java.desktop,java.logging,java.management,java.naming,jdk.crypto.ec,jdk.localedata,jdk.unsupported
jdks=${JDK_CACHE:-$HOME/.cache/droidthings-jdk}
out=$PWD/desktop/build/packages
work=${WORK_DIR:-$PWD/desktop/build/package-work}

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
if [ ! -d "$jdks/$jbr" ]; then
    url=https://cache-redirector.jetbrains.com/intellij-jbr/$jbr.tar.gz
    curl -fsSL -o "$jdks/$jbr.tar.gz" "$url"
    curl -fsSL -o "$jdks/$jbr.checksum" "$url.checksum"
    (cd "$jdks" && sha512sum -c "$jbr.checksum" && mkdir "$jbr.part" && tar xzf "$jbr.tar.gz" -C "$jbr.part" --strip-components 1)
    mv "$jdks/$jbr.part" "$jdks/$jbr"
    rm "$jdks/$jbr.tar.gz"
fi
jbr=$jdks/$jbr
windows=$jdks/windows/jdk-$jdk

[ -n "${LIBS_READY:-}" ] || ./gradlew -q :desktop:linuxLibs :desktop:windowsLibs
rm -rf "$work" "$out"
mkdir -p "$work" "$out"

link() { # Java that links, jmods, extra modules, target
    "$1/bin/jlink" --module-path "$2" --add-modules "$modules$3" --include-locales=en,ru,he,de,fr,es \
        --strip-debug --no-header-files --no-man-pages --compress zip-6 --output "$4"
}

echo "Linux"
link "$jbr" "$jbr/jmods" "" "$work/runtime-linux"
"$java/bin/jpackage" --type app-image --name DroidThings --app-version "$version" --dest "$work/linux" \
    --input desktop/build/libs-linux --main-jar desktop.jar --main-class "$main" \
    --runtime-image "$work/runtime-linux" --icon desktop/src/main/resources/icon.png
cp LICENSE "$work/linux/DroidThings/"
tar czf "$out/DroidThings-$version-linux-x64.tar.gz" -C "$work/linux" DroidThings
# jpackage's own .deb names libraries that only the newest Ubuntu has, and its menu entry can fail to install.
deb=$work/deb
mkdir -p "$deb/DEBIAN" "$deb/opt" "$deb/usr/share/doc/droidthings" "$deb/usr/bin" "$deb/usr/share/applications" "$deb/usr/share/icons/hicolor/512x512/apps"
cp -r "$work/linux/DroidThings" "$deb/opt/droidthings"
ln -s /opt/droidthings/bin/DroidThings "$deb/usr/bin/droidthings"
ln -s /opt/droidthings/LICENSE "$deb/usr/share/doc/droidthings/copyright"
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
Depends: libc6 (>= 2.31), libx11-6, libxext6, libxi6, libxrender1, libxtst6, libfontconfig1, libgl1, libasound2t64 | libasound2, libwayland-client0, libwayland-cursor0, libxkbcommon0
Recommends: libgtk-3-0t64 | libgtk-3-0
Description: Remote control for Draw Things on a Mac
END
chmod -R u=rwX,go=rX "$deb"
fakeroot dpkg-deb --build -Zxz "$deb" "$out/DroidThings-$version-linux-x64.deb" > /dev/null

echo "Windows"
app=$work/windows/DroidThings
mkdir -p "$app/app"
link "$java" "$windows/jmods" ",jdk.accessibility" "$app/runtime"
cp desktop/build/libs-windows/*.jar "$app/app/"
cp LICENSE "$app/LICENSE.txt"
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
