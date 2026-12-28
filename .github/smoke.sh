#!/usr/bin/env bash
# Runs inside the emulator-runner script step, as one shell.
set -u
adb install -r apk/freshstart-*.apk
adb shell am start -W -n com.freshstart.app/.MainActivity
sleep 10
PID=$(adb shell pidof com.freshstart.app | tr -d '\r')
if [ -z "$PID" ]; then
  echo "::error::app not running 10s after launch"
  echo "----- crash buffer -----"
  adb logcat -d -b crash | tail -60
  echo "----- app log -----"
  adb logcat -d | grep -iE "freshstart|AndroidRuntime|FATAL" | tail -60
  exit 1
fi
echo "running pid=$PID"
adb shell input tap 540 1200 || true
sleep 3
PID2=$(adb shell pidof com.freshstart.app | tr -d '\r')
if [ -z "$PID2" ]; then
  echo "::error::app died after the first tap"
  adb logcat -d -b crash | tail -60
  exit 1
fi
echo "still running pid=$PID2"
