#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$PROJECT_DIR"

BUILD_TYPE="debug"
RUN_TESTS=false

for arg in "$@"; do
    case "$arg" in
        debug|release|all)
            BUILD_TYPE="$arg"
            ;;
        --test)
            RUN_TESTS=true
            ;;
        -h|--help)
            echo "Usage: ./scripts/build.sh [debug|release|all] [--test]"
            echo "  debug    Build debug APK (default)"
            echo "  release  Build R8-minified release APK"
            echo "  all      Build both debug and release APKs"
            echo "  --test   Run JVM unit tests before building APKs"
            exit 0
            ;;
        *)
            echo "Unknown argument: $arg" >&2
            echo "Run './scripts/build.sh --help' for usage." >&2
            exit 1
            ;;
    esac
done

TASKS=()
if [[ "$RUN_TESTS" == true ]]; then
    TASKS+=(":core:model:test" "testDebugUnitTest")
fi

case "$BUILD_TYPE" in
    debug)
        TASKS+=(":app:assembleDebug")
        ;;
    release)
        TASKS+=(":app:assembleRelease")
        ;;
    all)
        TASKS+=(":app:assembleDebug" ":app:assembleRelease")
        ;;
esac

echo "Running Gradle tasks: ${TASKS[*]}"
./gradlew "${TASKS[@]}"

DIST_DIR="$PROJECT_DIR/dist"
SHARE_DIR="${DOXIVA_SHARE_DIR:-$HOME/Public/shared}"
mkdir -p "$DIST_DIR"

echo ""
echo "Build complete. Generated APK(s) in $DIST_DIR:"
if [[ "$BUILD_TYPE" == "debug" || "$BUILD_TYPE" == "all" ]]; then
    for apk in "$PROJECT_DIR/app/build/outputs/apk/debug/"*.apk; do
        [[ -e "$apk" ]] || continue
        cp -f "$apk" "$DIST_DIR/"
        echo "  Debug:   $DIST_DIR/$(basename "$apk")"
        if [[ -d "$SHARE_DIR" && -w "$SHARE_DIR" ]]; then
            cp -f "$apk" "$SHARE_DIR/"
            echo "  Shared:  $SHARE_DIR/$(basename "$apk")"
        fi
    done
fi
if [[ "$BUILD_TYPE" == "release" || "$BUILD_TYPE" == "all" ]]; then
    for apk in "$PROJECT_DIR/app/build/outputs/apk/release/"*.apk; do
        [[ -e "$apk" ]] || continue
        cp -f "$apk" "$DIST_DIR/"
        echo "  Release: $DIST_DIR/$(basename "$apk")"
        if [[ -d "$SHARE_DIR" && -w "$SHARE_DIR" ]]; then
            cp -f "$apk" "$SHARE_DIR/"
            echo "  Shared:  $SHARE_DIR/$(basename "$apk")"
        fi
    done
fi
