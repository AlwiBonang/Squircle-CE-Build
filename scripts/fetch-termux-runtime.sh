#!/usr/bin/env bash
# Downloads what the built-in Termux terminal needs and puts it where Gradle packs it into the app:
#   - proot, its loader and libtalloc (Termux packages, aarch64)  -> feature-terminal/impl/src/main/jniLibs/arm64-v8a
#   - the official Termux bootstrap (aarch64)                      -> feature-terminal/impl/src/main/assets/termux
# Run it once in Termux (needs curl, dpkg, unzip), then commit the files and build.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JNI="$ROOT/feature-terminal/impl/src/main/jniLibs/arm64-v8a"
ASSETS="$ROOT/feature-terminal/impl/src/main/assets/termux"
REPO="${TERMUX_REPO:-https://packages.termux.dev/apt/termux-main}"
PREFIX_IN_DEB="data/data/com.termux/files/usr"

for tool in curl dpkg-deb unzip awk; do
    command -v "$tool" >/dev/null || { echo "Missing '$tool'. In Termux: pkg install curl dpkg unzip" >&2; exit 1; }
done

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$JNI" "$ASSETS"

# proot is started from the native library folder, so the app has to keep its libraries extracted there.
GRADLE="$ROOT/app/build.gradle.kts"
if ! grep -q 'useLegacyPackaging' "$GRADLE"; then
    echo "==> app/build.gradle.kts: extract native libraries"
    sed -i '/^    packaging {$/a\        jniLibs {\n            useLegacyPackaging = true\n            keepDebugSymbols += setOf("**/libproot.so", "**/libproot-loader.so", "**/libtalloc.so")\n        }' "$GRADLE"
    grep -q 'useLegacyPackaging' "$GRADLE" || { echo "Couldn't edit $GRADLE: add jniLibs { useLegacyPackaging = true } to packaging {} by hand" >&2; exit 1; }
fi

echo "==> Package index"
curl -fSL "$REPO/dists/stable/main/binary-aarch64/Packages" -o "$TMP/Packages"

# Prints the Filename of a package from the Packages index.
deb_file() {
    awk -v pkg="$1" 'BEGIN { RS = ""; FS = "\n" }
        {
            name = ""; file = ""
            for (i = 1; i <= NF; i++) {
                if ($i ~ /^Package: /)  name = substr($i, 10)
                if ($i ~ /^Filename: /) file = substr($i, 11)
            }
            if (name == pkg) { print file; exit }
        }' "$TMP/Packages"
}

fetch_deb() {
    local file
    file="$(deb_file "$1")"
    [ -n "$file" ] || { echo "Package '$1' not found in $REPO" >&2; exit 1; }
    echo "==> $1 ($file)" >&2
    curl -fSL "$REPO/$file" -o "$TMP/$1.deb"
    mkdir -p "$TMP/$1"
    dpkg-deb -x "$TMP/$1.deb" "$TMP/$1"
}

fetch_deb proot
fetch_deb libtalloc

PROOT_DIR="$TMP/proot/$PREFIX_IN_DEB"
TALLOC_DIR="$TMP/libtalloc/$PREFIX_IN_DEB"

cp "$PROOT_DIR/bin/proot" "$JNI/libproot.so"
cp "$PROOT_DIR/libexec/proot/loader" "$JNI/libproot-loader.so"

# libtalloc.so.2 is a symlink to libtalloc.so.2.x.y: copy the real file.
TALLOC="$(ls "$TALLOC_DIR"/lib/libtalloc.so.2.* 2>/dev/null | head -n 1 || true)"
[ -n "$TALLOC" ] || { echo "libtalloc.so.2.* not found in the package" >&2; exit 1; }
cp "$TALLOC" "$JNI/libtalloc.so"
chmod 755 "$JNI"/*.so

echo "==> Termux bootstrap"
TAG="${BOOTSTRAP_TAG:-}"
if [ -z "$TAG" ]; then
    # The releases feed is read like a web page. The GitHub API answers 403 on shared mobile connections.
    if curl -fSL "https://github.com/termux/termux-packages/releases.atom" -o "$TMP/releases.atom"; then
        { grep -o 'releases/tag/bootstrap-[^"<&]*' "$TMP/releases.atom" || true; } | sed 's#releases/tag/##' > "$TMP/tags.txt"
        TAG="$({ grep -E 'apt[.-]android-7' "$TMP/tags.txt" || true; } | head -n 1)"
        [ -n "$TAG" ] || TAG="$(head -n 1 "$TMP/tags.txt")"
    fi
fi
if [ -z "$TAG" ]; then
    echo "    feed gave no bootstrap release, trying the GitHub API"
    if curl -fSL "https://api.github.com/repos/termux/termux-packages/releases?per_page=60" -o "$TMP/releases.json"; then
        TAG="$({ grep -o '"tag_name": *"bootstrap-[^"]*"' "$TMP/releases.json" || true; } | sed 's/.*"\(bootstrap-[^"]*\)"/\1/' | head -n 1)"
    fi
fi
TAG="${TAG//+/%2B}"
[ -n "$TAG" ] || { echo "No bootstrap release found. Set BOOTSTRAP_TAG=bootstrap-YYYY.MM.DD-r1+apt-android-7" >&2; exit 1; }
echo "    release: $TAG"
curl -fSL "https://github.com/termux/termux-packages/releases/download/$TAG/bootstrap-aarch64.zip" \
    -o "$TMP/bootstrap-aarch64.zip"
unzip -tq "$TMP/bootstrap-aarch64.zip" >/dev/null
unzip -l "$TMP/bootstrap-aarch64.zip" > "$TMP/bootstrap-list.txt"
grep -q 'SYMLINKS.txt' "$TMP/bootstrap-list.txt" || { echo "Unexpected bootstrap layout (no SYMLINKS.txt)" >&2; exit 1; }
cp "$TMP/bootstrap-aarch64.zip" "$ASSETS/bootstrap-aarch64.zip"
echo "$TAG" > "$ASSETS/bootstrap-release.txt"


echo
echo "Done:"
ls -l "$JNI" "$ASSETS"
echo
echo "Now: git add -A && git commit -m 'Add built-in Termux runtime' && git push"
