#!/usr/bin/env bash
# Makes the Linux and Windows packages on a Mac. Needs Docker that can run x64 images, such as
# colima start --vm-type vz --vz-rosetta
set -euo pipefail
cd "$(dirname "$0")/.."

./gradlew -q :desktop:linuxLibs :desktop:windowsLibs
docker build -q --platform linux/amd64 -t droidthings-package - < tools/package.Dockerfile
# The Java downloads stay in a volume and the work in the container: folders shared with the Mac lose file rights.
docker run --rm --platform linux/amd64 -v "$PWD:/project" -v droidthings-jdk:/jdk \
    -e JDK_CACHE=/jdk -e WORK_DIR=/tmp/package-work -e LIBS_READY=1 \
    droidthings-package /project/tools/package_desktop.sh
