#!/usr/bin/env bash
# Type check of the edited decoy-photo sources (ADR-520) against the jars of the emulator tree.
# Usage: typecheck-bait-local.sh mp|esp [--probe]   (--probe plants an error: it must end FAILED)
set -eu
usage='usage: typecheck-bait-local.sh mp|esp [--probe]'
target=${1:?$usage}
probe=${2:-}
case "$probe" in ''|--probe) ;; *) echo "$usage" >&2; exit 2 ;; esac
tree=${AOSP_TREE:-$HOME/aosp/platform-primary}
soong=$tree/out-emulator/soong/.intermediates
repos=$(dirname "$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir)")/.worktrees
out=$(mktemp -d "${TMPDIR:-/tmp}/typecheck-bait.XXXXXX")

one() { # the first of the given jars that exists
    for jar in "$@"; do
        if [ -f "$jar" ]; then echo "$jar"; return 0; fi
    done
    echo "typecheck: FAILED, no jar at $1" >&2
    return 1
}

system=$soong/libcore/core-all-system-modules/android_common/system
[ -f "$system/release" ] || { echo "typecheck: FAILED, no system modules at $system" >&2; exit 1; }
cp_framework=$(one "$soong/frameworks/base/framework-minus-apex/android_common/combined/framework.jar")
cp_all=$(one "$soong/frameworks/base/framework/android_common/turbine-combined/framework.jar")
cp_icu=$(one "$soong/external/icu/android_icu4j/i18n.module.public.api.stubs.exportable.system.from-source/android_common/javac/i18n.module.public.api.stubs.exportable.system.from-source.jar")

case "$target" in
mp)
    repo=$repos/tripwire-bait-mp-split/src/com/android/providers/media
    dir=$soong/packages/providers/MediaProvider/MediaProvider/android_common
    module=$(one "$dir/combined/MediaProvider.jar" "$dir/javac/MediaProvider.jar")
    resources=$(one "$dir/busybox/R.jar")
    # MediaStore with its hidden members is the module's own framework jar, not the stubs inside framework.jar.
    store=$soong/packages/providers/MediaProvider/apex/framework/framework-mediaprovider.impl/android_common
    flags=$soong/packages/providers/MediaProvider/mediaprovider_flags_java_lib/android_common
    first=$(one "$store/javac/framework-mediaprovider.jar"):$(one "$flags/javac/mediaprovider_flags_java_lib.jar"):
    sources=("$repo/MediaProvider.java" "$repo/TripwireBait.java" "$repo/photopicker/data/ExternalDbFacade.java")
    if [ -f "$repo/DecoyFile.java" ]; then sources+=("$repo/DecoyFile.java"); fi
    probed=$repo/TripwireBait.java
    ;;
esp)
    repo=$repos/tripwire-bait-esp
    app=$tree/frameworks/base/packages/ExternalStorageProvider/src/com/android/externalstorage
    dir=$soong/frameworks/base/packages/ExternalStorageProvider/ExternalStorageProvider/android_common
    module=$(one "$dir/combined/ExternalStorageProvider.jar" "$dir/javac/ExternalStorageProvider.jar")
    resources=$(one "$dir/busybox/R.jar")
    probed=$repo/packages/ExternalStorageProvider/src/com/android/externalstorage/ExternalStorageProvider.java
    sources=("$repo/core/java/com/android/internal/content/storage/FileSystemProvider.java" "$probed"
        "$app/MountReceiver.java" "$app/TestDocumentsProvider.java")
    ;;
*) echo "$usage" >&2; exit 2 ;;
esac

if [ "$probe" = --probe ]; then
    copy=$out/probe/$(basename "$probed")
    mkdir -p "$out/probe"
    # The last line of a class file is its closing brace: the planted method goes before it.
    { sed '$d' "$probed"; echo 'void typecheckProbe() { undeclaredProbe(); }'; echo '}'; } > "$copy"
    for i in "${!sources[@]}"; do
        if [ "${sources[$i]}" = "$probed" ]; then sources[i]=$copy; fi
    done
fi

classpath=${first:-}$cp_framework:$cp_all:$cp_icu:$resources:$module
if javac -J-Xmx4g --system "$system" -source 17 -target 17 -nowarn -proc:none -implicit:none -XDstringConcat=inline \
        -classpath "$classpath" -d "$out/classes" "${sources[@]}"; then
    echo "typecheck: OK"
else
    echo "typecheck: FAILED"
    exit 1
fi
