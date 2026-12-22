# The Linux build of JMail (ARCHITECTURE.md 14.5): browser host, native image, smoke test, DEB, RPM and tar.gz, on any
# machine with Docker.
#
#   docker build -t jmail-linux-build packaging/linux
#   docker run --rm -v "<repository>:/src:ro" -v jmail-linux-cache:/root/.cache -v "<repository>/target/linux:/out" jmail-linux-build
#
# Oracle Linux 9 keeps the executables on glibc 2.34: they run on RHEL 9, Debian 12, Ubuntu 22.04 and newer.
# Native Image needs about 9 GB of memory: give Docker at least 12 GB.
FROM container-registry.oracle.com/graalvm/native-image:25-ol9

# Libraries the statically linked JavaFX and AWT link against; compiler, CMake and what libcef.so needs for the browser
# host; git for the build, rpmbuild and dpkg-deb (EPEL) for the packages; an X server for the smoke test, which opens the
# composer. libXxf86vm-devel is in the CodeReady Builder repository, which is off by default.
RUN microdnf install -y oracle-epel-release-el9 \
 && microdnf install -y --enablerepo=ol9_codeready_builder gtk3-devel libXtst-devel libXxf86vm-devel libXi-devel libXrender-devel mesa-libGL-devel \
      alsa-lib-devel freetype-devel fontconfig-devel libX11-devel git tar gzip bzip2 findutils which rpm-build dpkg \
      gcc-c++ make cmake binutils nss nspr atk at-spi2-atk at-spi2-core cups-libs libdrm mesa-libgbm alsa-lib libxkbcommon \
      libXcomposite libXdamage libXrandr libXfixes dbus-libs expat xorg-x11-server-Xvfb xorg-x11-xauth mesa-dri-drivers dejavu-sans-fonts \
 && microdnf clean all

ARG SBT_VERSION=2.1.2
RUN curl -fsSL "https://github.com/sbt/sbt/releases/download/v${SBT_VERSION}/sbt-${SBT_VERSION}.tgz" | tar -xz -C /opt \
 && ln -s /opt/sbt/bin/sbt /usr/local/bin/sbt

# File names are UTF-8 in the build too; the image sets no locale.
ENV LC_ALL=C.UTF-8

COPY build.sh /usr/local/bin/jmail-build
# The script may come from a Windows checkout with CRLF line endings.
RUN sed -i 's/\r$//' /usr/local/bin/jmail-build && chmod +x /usr/local/bin/jmail-build

ENTRYPOINT ["/usr/local/bin/jmail-build"]
CMD ["installer"]
