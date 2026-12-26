#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$PROJECT_DIR"

# Locate Android SDK
if [[ -n "${ANDROID_HOME:-}" && -d "${ANDROID_HOME}" ]]; then
  SDK_ROOT="$ANDROID_HOME"
elif [[ -n "${ANDROID_SDK_ROOT:-}" && -d "${ANDROID_SDK_ROOT}" ]]; then
  SDK_ROOT="$ANDROID_SDK_ROOT"
elif [[ -d "/usr/local/share/android-commandlinetools" ]]; then
  SDK_ROOT="/usr/local/share/android-commandlinetools"
elif [[ -d "$HOME/Library/Android/sdk" ]]; then
  SDK_ROOT="$HOME/Library/Android/sdk"
else
  echo "Error: Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT." >&2
  exit 1
fi

EMULATOR_BIN="$SDK_ROOT/emulator/emulator"
ADB_BIN="$SDK_ROOT/platform-tools/adb"

if [[ ! -x "$EMULATOR_BIN" ]]; then
  echo "Error: emulator binary not found at $EMULATOR_BIN" >&2
  exit 1
fi
if [[ ! -x "$ADB_BIN" ]]; then
  echo "Error: adb not found at $ADB_BIN" >&2
  exit 1
fi

HEADLESS=false
WAIT_FOR_BOOT=false
INSTALL_APP=false
BUILD_FIRST=false
VARIANT="debug"
AVD_NAME=""

for arg in "$@"; do
  case "$arg" in
    --headless|--no-window)
      HEADLESS=true
      ;;
    --wait)
      WAIT_FOR_BOOT=true
      ;;
    --install|-i)
      INSTALL_APP=true
      WAIT_FOR_BOOT=true
      ;;
    --build|-b)
      BUILD_FIRST=true
      INSTALL_APP=true
      WAIT_FOR_BOOT=true
      ;;
    debug|release)
      VARIANT="$arg"
      ;;
    -h|--help)
      echo "Usage: ./scripts/emulator.sh [AVD_NAME] [OPTIONS]"
      echo "  AVD_NAME          Optional AVD name (defaults to first available AVD)"
      echo "  --install, -i     Wait for boot, install APK, and launch Doxiva"
      echo "  --build, -b       Rebuild APK before installing (implies --install)"
      echo "  debug|release     APK variant to install (default: debug)"
      echo "  --headless        Launch emulator without a GUI window"
      echo "  --wait            Wait until Android finishes booting"
      exit 0
      ;;
    *)
      AVD_NAME="$arg"
      ;;
  esac
done

# Start emulator if no device/emulator is currently attached
if "$ADB_BIN" devices | grep -qE '^[^[:space:]]+[[:space:]]+device$'; then
  RUNNING_ID="$("$ADB_BIN" devices | awk '/^[^[:space:]]+[[:space:]]+device$/{print $1; exit}')"
  echo "Device/emulator already running: $RUNNING_ID"
else
  if [[ -z "$AVD_NAME" ]]; then
    AVD_NAME="$("$EMULATOR_BIN" -list-avds | head -n 1 || true)"
  fi
  if [[ -z "$AVD_NAME" ]]; then
    echo "Error: No Android Virtual Devices (AVDs) found." >&2
    exit 1
  fi

  FLAGS=(-avd "$AVD_NAME" -no-snapshot-save)
  if [[ "$HEADLESS" == true ]]; then
    FLAGS+=(-no-window -no-audio)
  fi

  echo "Starting AVD '$AVD_NAME'..."
  nohup "$EMULATOR_BIN" "${FLAGS[@]}" >/tmp/doxiva-emulator.log 2>&1 &
  echo "Emulator launched in background (PID: $!). Logs: /tmp/doxiva-emulator.log"
fi

if [[ "$WAIT_FOR_BOOT" == true ]]; then
  echo "Waiting for emulator to boot..."
  "$ADB_BIN" wait-for-device
  while [[ "$("$ADB_BIN" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" != "1" ]]; do
    sleep 2
  done
  echo "Emulator is ready."
fi

if [[ "$INSTALL_APP" == true ]]; then
  APK_PATH="$PROJECT_DIR/dist/Doxiva-v0.1.0-${VARIANT}.apk"
  if [[ "$BUILD_FIRST" == true || ! -f "$APK_PATH" ]]; then
    echo "Building $VARIANT APK..."
    "$SCRIPT_DIR/package-apk.sh" "$VARIANT"
  fi
  if [[ ! -f "$APK_PATH" ]]; then
    echo "Error: APK not found at $APK_PATH" >&2
    exit 1
  fi
  echo "Installing $(basename "$APK_PATH")..."
  "$ADB_BIN" install -r "$APK_PATH"
  echo "Launching Doxiva..."
  "$ADB_BIN" shell am start -n com.doxiva.app/.MainActivity
  echo "Done!"
fi
