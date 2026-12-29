#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only

set -euo pipefail

: "${QT_ANDROID_PATH:?Set QT_ANDROID_PATH to the Qt android_arm64_v8a installation}"
: "${QT_HOST_PATH:?Set QT_HOST_PATH to the matching host Qt installation}"
: "${ANDROID_SDK_ROOT:?Set ANDROID_SDK_ROOT to the Android SDK}"
: "${ANDROID_NDK_ROOT:?Set ANDROID_NDK_ROOT to the Android NDK}"

script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
source_dir=$(cd -- "$script_dir/../../.." && pwd)
build_dir=${1:-"$source_dir/build/android-arm64"}
if (($# > 0)); then
    shift
fi

framework_dir="$source_dir/muse"
framework_patch="$script_dir/muse-framework.patch"
if [[ ! -f "$framework_dir/framework/CMakeLists.txt" ]]; then
    echo "Initialize submodules with git submodule update --init before building." >&2
    exit 1
fi
if ! git -C "$framework_dir" apply --reverse --check "$framework_patch" 2>/dev/null; then
    git -C "$framework_dir" apply --check "$framework_patch"
    git -C "$framework_dir" apply "$framework_patch"
fi

cmake -S "$source_dir" -B "$build_dir" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$QT_ANDROID_PATH/lib/cmake/Qt6/qt.toolchain.cmake" \
    -DQT_HOST_PATH="$QT_HOST_PATH" \
    -DANDROID_SDK_ROOT="$ANDROID_SDK_ROOT" \
    -DANDROID_NDK_ROOT="$ANDROID_NDK_ROOT" \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-28 \
    "$@"
cmake --build "$build_dir" --target MuseScoreStudio_make_apk
