# What tools/package_desktop.sh needs, for tools/package_on_mac.sh.
FROM amd64/ubuntu:24.04
RUN apt-get update -q && DEBIAN_FRONTEND=noninteractive apt-get install -yq --no-install-recommends \
        binutils ca-certificates curl dpkg-dev fakeroot file nsis python3-pip unzip xz-utils zip \
    && pip3 install --break-system-packages -q lief
