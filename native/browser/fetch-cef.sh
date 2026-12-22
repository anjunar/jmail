#!/bin/bash
# Downloads the CEF distribution the browser host is built with (ARCHITECTURE.md 11.4), checks it and unpacks it.
#   native/browser/fetch-cef.sh <folder>     prints the path of the distribution, for -DCEF_ROOT
# The checksums are those of https://cef-builds.spotifycdn.com/index.json; a new version changes all lines here.
set -euo pipefail
version='158.0.7+g8900448+chromium-158.0.8127.108'
case "$(uname -s)" in
  Linux) platform=linux64 sha1=8254a68ce46a6eff19c76ad964dcab5f5d50b02d ;;
  MINGW* | MSYS* | CYGWIN*) platform=windows64 sha1=2b5634cb982bdac9463a161e009240fcb2601726 ;;
  *) echo "The browser host is for Windows and Linux" >&2; exit 1 ;;
esac
folder=$1
name="cef_binary_${version}_${platform}_minimal"
archive="$folder/cef-download/$name.tar.bz2"
mkdir -p "$folder/cef-download"
if ! echo "$sha1 *$archive" | sha1sum --check --status 2>/dev/null; then
  curl -fsSL --retry 3 -o "$archive" "https://cef-builds.spotifycdn.com/${name//+/%2B}.tar.bz2"
  echo "$sha1 *$archive" | sha1sum --check --status || { echo "Wrong checksum: $archive" >&2; exit 1; }
fi
[ -f "$folder/$name/cmake/FindCEF.cmake" ] || tar -xjf "$archive" -C "$folder"
echo "$folder/$name"
