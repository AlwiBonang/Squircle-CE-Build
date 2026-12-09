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
    sed -i '/^    packaging {$/a\        jniLibs {\n            useLegacyPackaging = true\n            keepDebugSymbols += setOf("**/libproot.so", "**/libproot-loader.so", "**/libd_*.so")\n        }' "$GRADLE"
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

# Names of the packages $1 depends on (first alternative, no version), one per line.
deps_of() {
    awk -v pkg="$1" 'BEGIN { RS = ""; FS = "\n" }
        {
            name = ""; deps = ""
            for (i = 1; i <= NF; i++) {
                if ($i ~ /^Package: /) name = substr($i, 10)
                if ($i ~ /^Depends: /) deps = substr($i, 10)
            }
            if (name == pkg) { print deps; exit }
        }' "$TMP/Packages" | tr ',' '\n' | sed 's/|.*//; s/(.*//; s/ //g' | grep -v '^$' || true
}

# Copies the shared libraries of an unpacked package into jniLibs as libd_<soname>.so (apps may only load lib*.so).
# A symlink such as libtalloc.so.2 -> libtalloc.so.2.5.0 tells the soname of the real file.
ship_libs() {
    local libdir="$1/$PREFIX_IN_DEB/lib" f l n real soname
    for f in "$libdir"/lib*.so*; do
        [ -f "$f" ] && [ ! -L "$f" ] || continue
        real="$(readlink -f "$f")"
        soname="$(basename "$f")"
        for l in "$libdir"/lib*.so*; do
            [ -L "$l" ] || continue
            [ "$(readlink -f "$l")" = "$real" ] || continue
            n="$(basename "$l")"
            case "$n" in *.so.[0-9]|*.so.[0-9][0-9]) soname="$n" ;; esac
        done
        case "$soname" in
            *.so) cp "$f" "$JNI/libd_$soname" ;;
            *)    cp "$f" "$JNI/libd_$soname.so" ;;
        esac
        echo "    library: libd_$soname" >&2
    done
}

rm -f "$JNI"/*.so

fetch_deb proot
cp "$TMP/proot/$PREFIX_IN_DEB/bin/proot" "$JNI/libproot.so"
cp "$TMP/proot/$PREFIX_IN_DEB/libexec/proot/loader" "$JNI/libproot-loader.so"

# proot needs libtalloc, libandroid-shmem...: every library package it depends on, and theirs in turn.
declare -A SEEN=([proot]=1)
QUEUE=()
while read -r dep; do QUEUE+=("$dep"); done < <(deps_of proot)
while [ "${#QUEUE[@]}" -gt 0 ]; do
    pkg="${QUEUE[0]}"
    QUEUE=("${QUEUE[@]:1}")
    [ -z "${SEEN[$pkg]:-}" ] || continue
    SEEN[$pkg]=1
    case "$pkg" in lib*) ;; *) continue ;; esac
    [ -n "$(deb_file "$pkg")" ] || { echo "    (skipping $pkg: not a Termux package)" >&2; continue; }
    fetch_deb "$pkg"
    ship_libs "$TMP/$pkg"
    while read -r dep; do QUEUE+=("$dep"); done < <(deps_of "$pkg")
done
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
