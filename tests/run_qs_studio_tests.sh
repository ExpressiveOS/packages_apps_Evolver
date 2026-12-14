#!/usr/bin/env bash
# SPDX-FileCopyrightText: ExpressiveOS
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOP="$(cd "$SCRIPT_DIR/../../../.." && pwd)"

EVOLVER_ROOT="$SCRIPT_DIR/.."
EVOLVER_CATALOG="$EVOLVER_ROOT/src/org/expressiveos/settings/whatsnew/WhatsNewCatalog.kt"
SYSUI_CONTRACT="$TOP/frameworks/base/packages/SystemUI/src/com/android/systemui/eos/whatsnew/WhatsNewTourContract.kt"

if [[ -f "$SYSUI_CONTRACT" ]]; then
    EVOLVER_REV="$(sed -nE 's/.*const val LATEST_CATALOG_REV(:[[:space:]]*Int)?[[:space:]]*=[[:space:]]*([0-9]+).*/\2/p' "$EVOLVER_CATALOG" | head -n 1)"
    SYSUI_REV="$(sed -nE 's/.*const val LATEST_CATALOG_REV(:[[:space:]]*Int)?[[:space:]]*=[[:space:]]*([0-9]+).*/\2/p' "$SYSUI_CONTRACT" | head -n 1)"
    if [[ -z "$EVOLVER_REV" || -z "$SYSUI_REV" || "$EVOLVER_REV" != "$SYSUI_REV" ]]; then
        echo "LATEST_CATALOG_REV mismatch: Evolver='$EVOLVER_REV' vs SystemUI='$SYSUI_REV'" >&2
        exit 1
    fi
    echo "Verified cross-repo LATEST_CATALOG_REV parity: $EVOLVER_REV"
fi

KOTLINC="$TOP/external/kotlinc/bin/kotlinc"
JAVA_BIN="$TOP/prebuilts/jdk/jdk25/linux-x86/bin/java"
FW_JAR="$TOP/out/soong/.intermediates/frameworks/base/framework-minus-apex"
FW_JAR="$FW_JAR/android_common/jarjar/framework.jar"
ROBO_DIR="$TOP/out/host/linux-x86/testcases/SystemUiEosRoboTests"
ROBO_JAR="$ROBO_DIR/SystemUiEosRoboTests.jar"
ANDROID_ALL_DIR="$TOP/out/host/linux-x86/testcases/android-all"
ANDROID_CURRENT="$ANDROID_ALL_DIR/android-all-current-robolectric-r0.jar"

for req in "$KOTLINC" "$JAVA_BIN" "$FW_JAR" "$ROBO_JAR" "$ANDROID_CURRENT"; do
    if [[ ! -f "$req" ]]; then
        echo "Missing required build artifact: $req" >&2
        exit 1
    fi
done

TMPD="$(mktemp -d)"
trap 'rm -rf "$TMPD"' EXIT

timeout --kill-after=10 120 "$KOTLINC" \
    -cp "$FW_JAR:$ROBO_JAR:$ANDROID_CURRENT" \
    -d "$TMPD" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/preferences/QSTileIconShapes.kt" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/fragments/quicksettings/EosQsStudioSync.kt" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/whatsnew/WhatsNewCatalog.kt" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/whatsnew/WhatsNewStateController.kt" \
    "$SCRIPT_DIR/src/org/expressiveos/settings/fragments/quicksettings/EosQsStudioSyncInteropTest.kt" \
    "$SCRIPT_DIR/src/org/expressiveos/settings/whatsnew/WhatsNewStateControllerTest.kt"

cd "$ROBO_DIR"
timeout --kill-after=10 300 "$JAVA_BIN" \
    -Drobolectric=true \
    -Drobolectric.offline=true \
    -Drobolectric.dependency.dir="$ANDROID_ALL_DIR" \
    --add-modules=jdk.compiler \
    --add-opens=java.base/jdk.internal.ref=ALL-UNNAMED \
    --add-opens=java.base/java.lang=ALL-UNNAMED \
    --add-opens=java.base/java.lang.reflect=ALL-UNNAMED \
    --add-opens=java.base/jdk.internal.util.random=ALL-UNNAMED \
    --add-opens=java.base/java.io=ALL-UNNAMED \
    --add-opens=java.base/java.net=ALL-UNNAMED \
    --add-opens=java.base/java.nio=ALL-UNNAMED \
    --add-opens=java.base/java.security=ALL-UNNAMED \
    --add-opens=java.base/java.text=ALL-UNNAMED \
    --add-opens=java.base/java.util=ALL-UNNAMED \
    --add-opens=java.base/jdk.internal.access=ALL-UNNAMED \
    --add-opens=java.desktop/java.awt.font=ALL-UNNAMED \
    --add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED \
    --add-opens=jdk.compiler/com.sun.tools.javac.main=ALL-UNNAMED \
    --add-opens=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED \
    -Dnet.bytebuddy.experimental=true \
    -cp "$TMPD:$ROBO_JAR:$ANDROID_CURRENT" \
    org.junit.runner.JUnitCore \
    org.expressiveos.settings.fragments.quicksettings.EosQsStudioSyncInteropTest \
    org.expressiveos.settings.whatsnew.WhatsNewStateControllerTest
