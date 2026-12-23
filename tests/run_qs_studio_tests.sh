#!/usr/bin/env bash
# SPDX-FileCopyrightText: ExpressiveOS
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOP="$(cd "$SCRIPT_DIR/../../../.." && pwd)"

EVOLVER_ROOT="$SCRIPT_DIR/.."
EVOLVER_CATALOG="$EVOLVER_ROOT/src/org/expressiveos/settings/whatsnew/WhatsNewCatalog.kt"
EVOLVER_CONTROLLER="$EVOLVER_ROOT/src/org/expressiveos/settings/whatsnew/WhatsNewStateController.kt"
SYSUI_CONTRACT="$TOP/frameworks/base/packages/SystemUI/src/com/android/systemui/eos/whatsnew/WhatsNewTourContract.kt"
SYSUI_PIE_CONFIG="$TOP/frameworks/base/packages/SystemUI/src/com/android/systemui/eos/pie/PieConfig.kt"

for contract_file in "$EVOLVER_CATALOG" "$EVOLVER_CONTROLLER" "$SYSUI_CONTRACT" "$SYSUI_PIE_CONFIG"; do
    if [[ ! -f "$contract_file" ]]; then
        echo "Missing required cross-repo contract source file: $contract_file" >&2
        exit 1
    fi
done

python3 -B - "$EVOLVER_CATALOG" "$EVOLVER_CONTROLLER" "$SYSUI_CONTRACT" "$SYSUI_PIE_CONFIG" <<'PY_CONTRACT'
from pathlib import Path
import re
import sys

catalog_src = Path(sys.argv[1]).read_text()
controller_src = Path(sys.argv[2]).read_text()
sysui_contract_src = Path(sys.argv[3]).read_text()
pie_config_src = Path(sys.argv[4]).read_text()

def extract_const(src: str, name: str, label: str) -> str:
    m_int = re.search(rf'\bconst\s+val\s+{re.escape(name)}(?:\s*:\s*Int)?\s*=\s*(-?\d+)', src)
    if m_int:
        return m_int.group(1)
    m_str = re.search(rf'\bconst\s+val\s+{re.escape(name)}(?:\s*:\s*String)?\s*=\s*"([^"]*)"', src, re.S)
    if m_str:
        return m_str.group(1)
    raise AssertionError(f"Missing const val {name} in {label}")

shared_consts = [
    "LATEST_CATALOG_REV",
    "SETTINGS_PACKAGE",
    "TOUR_ACTIVITY_CLASS",
    "EXTRA_TOUR_MODE",
    "EXTRA_FROM_REV",
    "EXTRA_BUILD_VERSION",
    "MODE_UPDATE",
    "MODE_CLEAN_INSTALL",
    "MODE_REPLAY",
]
for key in shared_consts:
    ev_val = extract_const(catalog_src, key, "WhatsNewCatalog.kt")
    su_val = extract_const(sysui_contract_src, key, "WhatsNewTourContract.kt")
    if ev_val != su_val:
        raise AssertionError(f"Cross-repo mismatch for {key}: Evolver={ev_val!r} vs SystemUI={su_val!r}")

# Verify EOS_PIE_EDGES default parity (PIE_EDGES_BOTH == 2 == PieEdge.BOTH(2) == PieConfig.edge default)
ev_pie_both = int(extract_const(controller_src, "PIE_EDGES_BOTH", "WhatsNewStateController.kt"))
assert re.search(r'EOS_PIE_EDGES\s*,\s*PIE_EDGES_BOTH', controller_src), (
    "WhatsNewStateController must default EOS_PIE_EDGES to PIE_EDGES_BOTH"
)
m_pie_enum = re.search(r'\bBOTH\s*\(\s*(\d+)\s*\)', pie_config_src)
assert m_pie_enum, "Missing PieEdge.BOTH(id) in SystemUI PieConfig.kt"
su_pie_both = int(m_pie_enum.group(1))
assert re.search(r'\bval\s+edge\s*:\s*PieEdge\s*=\s*PieEdge\.BOTH\b', pie_config_src), (
    "SystemUI PieConfig.edge default is no longer PieEdge.BOTH"
)
if ev_pie_both != su_pie_both:
    raise AssertionError(f"EOS_PIE_EDGES default mismatch: Evolver={ev_pie_both} vs SystemUI={su_pie_both}")

print(
    f"Verified cross-repo parity: LATEST_CATALOG_REV={extract_const(catalog_src, 'LATEST_CATALOG_REV', 'WhatsNewCatalog.kt')}, "
    f"9/9 contract constants, EOS_PIE_EDGES default=BOTH({ev_pie_both})"
)
PY_CONTRACT

KOTLINC="$TOP/external/kotlinc/bin/kotlinc"
JAVA_BIN="$TOP/prebuilts/jdk/jdk25/linux-x86/bin/java"
FW_JAR="$TOP/out/soong/.intermediates/frameworks/base/framework-minus-apex"
FW_JAR="$FW_JAR/android_common/jarjar/framework.jar"
ROBO_DIR="$TOP/out/host/linux-x86/testcases/SystemUiEosRoboTests"
ROBO_JAR="$ROBO_DIR/SystemUiEosRoboTests.jar"
ANDROID_ALL_DIR="$TOP/out/host/linux-x86/testcases/android-all"
ANDROID_CURRENT="$ANDROID_ALL_DIR/android-all-current-robolectric-r0.jar"

JAVAC_BIN="$TOP/prebuilts/jdk/jdk25/linux-x86/bin/javac"
for req in "$KOTLINC" "$JAVA_BIN" "$JAVAC_BIN" "$FW_JAR" "$ROBO_JAR" "$ANDROID_CURRENT"; do
    if [[ ! -f "$req" ]]; then
        echo "Missing required build artifact: $req" >&2
        exit 1
    fi
done

TMPD="$(mktemp -d)"
trap 'rm -rf "$TMPD"' EXIT

timeout --kill-after=10 120 "$JAVAC_BIN" \
    -cp "$FW_JAR:$ANDROID_CURRENT" \
    -d "$TMPD" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/utils/ImageUtils.java" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/utils/StatusBarLogoImageUtils.java"

timeout --kill-after=10 120 "$KOTLINC" \
    -cp "$TMPD:$FW_JAR:$ROBO_JAR:$ANDROID_CURRENT" \
    -d "$TMPD" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/preferences/QSTileIconShapes.kt" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/fragments/quicksettings/EosQsStudioSync.kt" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/whatsnew/WhatsNewCatalog.kt" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/whatsnew/WhatsNewStateController.kt" \
    "$SCRIPT_DIR/src/org/expressiveos/settings/fragments/quicksettings/EosQsStudioSyncInteropTest.kt" \
    "$SCRIPT_DIR/src/org/expressiveos/settings/whatsnew/WhatsNewStateControllerTest.kt" \
    "$SCRIPT_DIR/src/org/expressiveos/settings/utils/GooglePhotosImagePickerUriTest.kt"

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
    org.expressiveos.settings.whatsnew.WhatsNewStateControllerTest \
    org.expressiveos.settings.utils.GooglePhotosImagePickerUriTest
