#!/bin/bash
# Builds logd's own unit tests, with the test of the clear at the lock of a Private Space, for this
# computer and runs them on the real classes. Only Binder, the credentials of a client and the
# socket of logd are stand-ins (test/on-host-logd).
#
#   run-logd-test.sh <repository with logd/> [<gtest filter>]
#
# AOSP=<source tree> (default ~/aosp/platform-primary) gives every file that the repository does not
# have. WORK=<directory> (default /var/tmp/names-logd) keeps the objects of the libraries.
set -euo pipefail

repo=$(realpath "$1")
filter=${2:-*}
here=$(dirname "$(realpath "$0")")
aosp=${AOSP:-$HOME/aosp/platform-primary}
work=${WORK:-/var/tmp/names-logd}
clang=$aosp/prebuilts/clang/host/linux-x86/clang-r596125
stand_ins=$here/on-host-logd

mkdir -p "$work/lib" "$work/src"
# One directory of sources: the tree, with the files of the repository over it.
rsync -a --delete "$aosp/system/logging/logd/" "$work/src/"
rsync -a "$repo/logd/" "$work/src/"

flags=(-std=gnu++20 -O1 -g -stdlib=libc++ -D_GNU_SOURCE -DANDROID_DEBUGGABLE=0 -DAUDITD_LOG_TAG=1003
    -DTAG_DEF_LOG_TAG=1005 -DLIBLOG_LOG_TAG=1006 -fsanitize=address,undefined -fno-sanitize-recover=all
    -I"$stand_ins" -I"$work/src"
    -I"$aosp/system/libbase/include" -I"$aosp/system/logging/liblog/include"
    -I"$aosp/system/core/libcutils/include" -I"$aosp/system/core/libutils/include"
    -I"$aosp/system/core/libutils/binder/include" -I"$aosp/system/core/libsystem/include"
    -I"$aosp/system/core/libsysutils/include" -I"$aosp/external/fmtlib/include"
    -I"$aosp/external/zstd/lib" -I"$aosp/external/zlib" -I"$aosp/external/googletest/googletest/include"
    -I"$aosp/external/googletest/googletest")
# The warnings that the build of Android switches off for every module.
strict=(-Wall -Wextra -Werror -Wthread-safety -Wno-c99-designator -Wno-missing-field-initializers
    -Wno-missing-designated-field-initializers -Wno-inconsistent-missing-override -Wno-unused-function)

compile() {  # <object> <source> [<flag> ...]
    local object=$1 source=$2
    shift 2
    if [[ $source == *.c || $source == *.S ]]; then
        "$clang/bin/clang" -O1 -g -DZSTD_DISABLE_ASM -I"$aosp/external/zstd/lib" -c "$source" -o "$object" "$@"
    else
        "$clang/bin/clang++" "${flags[@]}" -c "$source" -o "$object" "$@"
    fi
}

libraries=()
for name in chrono_utils cmsg file hex logging mapped_file parsebool posix_strerror_r process properties \
        result stringprintf strings threads errors_unix; do
    libraries+=("$aosp/system/libbase/$name.cpp")
done
for name in log_event_list log_event_write logger_name logger_read logger_write logprint properties \
        event_tag_map log_time; do
    [[ -f $aosp/system/logging/liblog/$name.cpp ]] && libraries+=("$aosp/system/logging/liblog/$name.cpp")
done
for name in FrameworkCommand FrameworkListener SocketClient SocketListener; do
    libraries+=("$aosp/system/core/libsysutils/src/$name.cpp")
done
libraries+=("$aosp/external/googletest/googletest/src/gtest-all.cc"
    "$aosp/external/googletest/googletest/src/gtest_main.cc")
for dir in common compress decompress; do
    libraries+=("$aosp/external/zstd/lib/$dir"/*.c)
done

objects=()
for source in "${libraries[@]}"; do
    object=$work/lib/$(basename "$(dirname "$source")")_$(basename "$source").o
    objects+=("$object")
    [[ $object -nt $source ]] || compile "$object" "$source" -w \
        $([[ $source == *.cpp ]] && echo -std=gnu++2b -include fcntl.h) &
    while (($(jobs -rp | wc -l) >= 8)); do wait -n; done
done
wait

sources=("$work/src"/{LogBufferElement,LogReaderThread,LogSize,LogStatistics,LogTags,LogdLock,PruneList}.cpp
    "$work/src"/{CompressionEngine,SerializedFlushToState,SerializedLogBuffer,SerializedLogChunk}.cpp
    "$work/src"/{SimpleLogBuffer,LogReaderList,CommandListener,LogdNativeService}.cpp
    "$work/src"/{logd_test,LogBufferTest,SerializedLogBufferTest,SerializedLogChunkTest}.cpp
    "$work/src/SerializedFlushToStateTest.cpp" "$stand_ins"/*.cpp)
# Without the patch there is nothing that it could compile with; the test of the commands runs then too.
[[ ! -f $work/src/UidRanges.h ]] || sources+=("$work/src/ClearUidsTest.cpp")
! grep -q clearUids "$work/src/binder/android/os/ILogd.aidl" || flags+=(-DILOGD_HAS_CLEAR_UIDS)
rm -f "$work"/*.o "$work/logd-unit-tests"
for source in "${sources[@]}"; do
    warn=("${strict[@]}")
    compile "$work/$(basename "$source").o" "$source" "${warn[@]}" || touch "$work/failed.o.error" &
    while (($(jobs -rp | wc -l) >= 8)); do wait -n; done
done
wait
if [[ -e $work/failed.o.error ]]; then
    rm -f "$work/failed.o.error"
    echo "compile: FAILED"
    exit 1
fi
"$clang/bin/clang++" -stdlib=libc++ -fuse-ld=lld -fsanitize=address,undefined "$work"/*.o "${objects[@]}" \
    -L"$clang/lib/x86_64-unknown-linux-gnu" -L"$clang/lib" -Wl,-rpath,"$clang/lib/x86_64-unknown-linux-gnu" \
    -Wl,-rpath,"$clang/lib" -lpthread -l:libz.so.1 -ldl -o "$work/logd-unit-tests"
echo "compile: OK"
# logd has one listener, for as long as it runs, and never frees its commands.
echo "leak:CommandListener::CommandListener" > "$work/leaks"
export LSAN_OPTIONS=suppressions=$work/leaks:print_suppressions=0 ASAN_SYMBOLIZER_PATH=$clang/bin/llvm-symbolizer
# What logd says of the clients that the tests let misbehave is left out.
"$work/logd-unit-tests" --gtest_brief=1 --gtest_filter="$filter" 2>&1 \
    | grep -v ' W SocketClient: \| W FrameworkListener: \|This test does nothing'
