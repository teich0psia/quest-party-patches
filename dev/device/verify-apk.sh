#!/usr/bin/env bash
# Checks the extension classes of a patched APK with the ART verifier of a connected device, without installing it.
# It finds errors in the injected smali that the SDK tools do not report. Needs JAVA_HOME and ANDROID_HOME.
# Usage: verify-apk.sh <patched.apk> [adb serial]
set -euo pipefail
apk=$1; adb=(adb ${2:+-s "$2"})
work=$(mktemp -d); trap 'rm -rf "$work"; "${adb[@]}" shell rm -rf /data/local/tmp/questparty-verify' EXIT
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1); platform=$(ls -d "$ANDROID_HOME"/platforms/* | sort -V | tail -1)
"$JAVA_HOME/bin/javac" --release 11 -cp "$platform/android.jar" -d "$work" "$(dirname "$0")/VerifyClasses.java" 2>&1 | grep -v warning || true
"$tools/d8" --lib "$platform/android.jar" --output "$work" "$work/VerifyClasses.class"
unzip -qo "$apk" 'classes*.dex' -d "$work/apk"
classes=$(for dex in "$work"/apk/*.dex; do "$tools/dexdump" "$dex" 2>/dev/null | grep -oE "Class descriptor  : 'Lapp/questparty/[^;]+" | sed "s/.*'L//; s#/#.#g"; done | sort -u)
[ -n "$classes" ] || { echo "No extension classes in the APK"; exit 1; }
"${adb[@]}" shell mkdir -p /data/local/tmp/questparty-verify
"${adb[@]}" push -q "$work/classes.dex" "$apk" /data/local/tmp/questparty-verify/ >/dev/null
"${adb[@]}" shell "cd /data/local/tmp/questparty-verify && chmod 444 * && CLASSPATH=classes.dex app_process / VerifyClasses /data/local/tmp/questparty-verify/$(basename "$apk") $(printf "'%s' " $classes)"
