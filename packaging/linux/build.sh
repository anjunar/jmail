#!/bin/bash
# Runs inside the image of packaging/linux/Dockerfile. /src is the repository (read-only), /out receives the results.
# The arguments are sbt commands, `installer` by default: native image, its smoke test, then DEB, RPM and tar.gz.
set -euo pipefail

# A copy of the sources, so the build neither writes into the checkout nor mixes its target folders.
rm -rf /work && mkdir -p /work
cd /src
tar --exclude=./.git --exclude=./.idea --exclude=./.bsp --exclude=./.bloop --exclude=./.metals --exclude=./.worktrees \
    --exclude='*/target' --exclude=./target -cf - . | tar -xf - -C /work
cd /work
find . -name '*.sh' -exec sed -i 's/\r$//' {} +

# The browser host, where build.sbt looks for it.
cef="$(bash native/browser/fetch-cef.sh /root/.cache/cef)"
cmake -S native/browser -B target/native/browser -DCMAKE_BUILD_TYPE=Release -DCEF_ROOT="$cef"
cmake --build target/native/browser --target jmail-browser --parallel "$(nproc)"

# Chromium refuses to run as root, as this container does. The browser is tried with the installed package instead
# (.github/workflows/installers.yml).
export JMAIL_SMOKE_WITHOUT=browser
xvfb-run -a sbt --server -batch "$@"

mkdir -p /out
rm -rf /out/jmail-image /out/installer
[ -d target/jmail-image ] && cp -a target/jmail-image /out/jmail-image
[ -d target/installer ] && cp -a target/installer /out/installer
ls -la /out/jmail-image /out/installer 2>/dev/null || true
