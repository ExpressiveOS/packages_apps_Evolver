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
FW_RES_APK="$TOP/out/soong/.intermediates/frameworks/base/core/res/framework-res/android_common/package-res.apk"
SETTINGS_INTERMEDIATES="$TOP/out/soong/.intermediates/packages/apps/Settings/Settings-core/android_common"
SETTINGS_R_TXT="$SETTINGS_INTERMEDIATES/R.txt"
SETTINGS_R_JAR="$SETTINGS_INTERMEDIATES/busybox/R.jar"
SETTINGS_CORE_JAR="$SETTINGS_INTERMEDIATES/withres/Settings-core.jar"
AAPT2_BIN="$TOP/out/host/linux-x86/bin/aapt2"
ROBO_DIR="$TOP/out/host/linux-x86/testcases/SystemUiEosRoboTests"
ROBO_JAR="$ROBO_DIR/SystemUiEosRoboTests.jar"
ANDROID_ALL_DIR="$TOP/out/host/linux-x86/testcases/android-all"
ANDROID_CURRENT="$ANDROID_ALL_DIR/android-all-current-robolectric-r0.jar"

JAVAC_BIN="$TOP/prebuilts/jdk/jdk25/linux-x86/bin/javac"
for req in "$KOTLINC" "$JAVA_BIN" "$JAVAC_BIN" "$AAPT2_BIN" "$FW_JAR" "$FW_RES_APK" "$SETTINGS_R_TXT" "$SETTINGS_R_JAR" "$SETTINGS_CORE_JAR" "$ROBO_JAR" "$ANDROID_CURRENT"; do
    if [[ ! -f "$req" ]]; then
        echo "Missing required build artifact: $req" >&2
        exit 1
    fi
done

TMPD="$(mktemp -d)"
trap 'rm -rf "$TMPD"' EXIT

# Validate all Evolver XML resources with real Android aapt2 and synthesize an up-to-date
# com.android.settings.R covering both Settings-core R.txt and any newly added Evolver XMLs.
timeout --kill-after=10 60 "$AAPT2_BIN" compile \
    --dir "$EVOLVER_ROOT/res" \
    -o "$TMPD/evolver_res.zip"

mkdir -p "$TMPD/thumbs_stub/values"
cat > "$TMPD/thumbs_stub/values/stubs.xml" <<'XML_STUB'
<resources>
    <style name="TextAppearance.SettingsLib.LabelMedium" parent="@android:style/TextAppearance.Material.Caption" />
</resources>
XML_STUB
cat > "$TMPD/thumbs_AndroidManifest.xml" <<'XML_MANIFEST'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.android.settings" />
XML_MANIFEST
timeout --kill-after=10 30 "$AAPT2_BIN" compile \
    "$TMPD/thumbs_stub/values/stubs.xml" \
    "$EVOLVER_ROOT/res/layout/volume_panel_style_thumbs.xml" \
    "$EVOLVER_ROOT/res/values/expressiveos_styles.xml" \
    "$EVOLVER_ROOT/res/values/expressiveos_dimens.xml" \
    "$EVOLVER_ROOT/res/values/expressiveos_strings.xml" \
    "$EVOLVER_ROOT/res/values/volume_panel_strings.xml" \
    -o "$TMPD/evolver_thumbs_compiled.zip"
timeout --kill-after=10 30 "$AAPT2_BIN" link \
    --auto-add-overlay \
    -I "$FW_RES_APK" \
    --manifest "$TMPD/thumbs_AndroidManifest.xml" \
    -o "$TMPD/evolver_thumbs_res.apk" \
    "$TMPD/evolver_thumbs_compiled.zip"

mkdir -p "$TMPD/r_java/com/android/settings"
python3 -B - "$SETTINGS_R_TXT" "$EVOLVER_ROOT/res" "$TMPD/r_java/com/android/settings/R.java" <<'PY_RGEN'
from collections import defaultdict
from pathlib import Path
import re
import sys

r_txt_path = Path(sys.argv[1])
res_dir = Path(sys.argv[2])
out_java = Path(sys.argv[3])

buckets: dict[str, set[str]] = defaultdict(set)
for line in r_txt_path.read_text().splitlines():
    parts = line.split()
    if len(parts) >= 4 and parts[0] == "int" and parts[1].isidentifier() and parts[2].isidentifier():
        buckets[parts[1]].add(parts[2])

id_re = re.compile(r'@\+id/([A-Za-z_][A-Za-z0-9_]*)')
for sub in res_dir.iterdir():
    if not sub.is_dir():
        continue
    res_type = sub.name.split("-", 1)[0]
    for f in sub.iterdir():
        if not f.is_file():
            continue
        stem = f.name.split(".", 1)[0]
        if res_type in {"layout", "xml", "drawable", "mipmap", "anim", "animator", "color", "menu", "raw"} and stem.isidentifier():
            buckets[res_type].add(stem)
        if f.suffix == ".xml":
            text = f.read_text(errors="ignore")
            for m in id_re.finditer(text):
                buckets["id"].add(m.group(1))

next_id = 0x7f800001
lines = ["package com.android.settings;", "public final class R {"]
for rtype in sorted(buckets):
    lines.append(f"  public static final class {rtype} {{")
    for name in sorted(buckets[rtype]):
        lines.append(f"    public static int {name} = 0x{next_id:08x};")
        next_id += 1
    lines.append("  }")
lines.append("}")
out_java.write_text("\n".join(lines) + "\n")
PY_RGEN

JAVA_SOURCES=(
    "$TMPD/r_java/com/android/settings/R.java"
    "$EVOLVER_ROOT/src/org/expressiveos/settings/utils/ImageUtils.java"
    "$EVOLVER_ROOT/src/org/expressiveos/settings/utils/StatusBarLogoImageUtils.java"
)
for optional_java in \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/fragments/themes/VolumePanelPreviewView.java" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/fragments/themes/VolumePanelStyleSettings.java"; do
    if [[ -f "$optional_java" ]]; then
        JAVA_SOURCES+=("$optional_java")
    fi
done

timeout --kill-after=10 120 "$JAVAC_BIN" \
    -cp "$FW_JAR:$SETTINGS_R_JAR:$SETTINGS_CORE_JAR:$ANDROID_CURRENT" \
    -d "$TMPD" \
    "${JAVA_SOURCES[@]}"

timeout --kill-after=10 120 "$KOTLINC" \
    -cp "$TMPD:$FW_JAR:$SETTINGS_R_JAR:$SETTINGS_CORE_JAR:$ROBO_JAR:$ANDROID_CURRENT" \
    -d "$TMPD" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/preferences/QSTileIconShapes.kt" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/fragments/quicksettings/EosQsStudioSync.kt" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/whatsnew/WhatsNewCatalog.kt" \
    "$EVOLVER_ROOT/src/org/expressiveos/settings/whatsnew/WhatsNewStateController.kt" \
    "$SCRIPT_DIR/src/org/expressiveos/settings/fragments/quicksettings/EosQsStudioSyncInteropTest.kt" \
    "$SCRIPT_DIR/src/org/expressiveos/settings/fragments/themes/VolumePanelStyleSettingsTest.kt" \
    "$SCRIPT_DIR/src/org/expressiveos/settings/whatsnew/WhatsNewStateControllerTest.kt" \
    "$SCRIPT_DIR/src/org/expressiveos/settings/utils/GooglePhotosImagePickerUriTest.kt"

cd "$ROBO_DIR"
timeout --kill-after=10 300 "$JAVA_BIN" \
    -Drobolectric=true \
    -Drobolectric.offline=true \
    -Drobolectric.dependency.dir="$ANDROID_ALL_DIR" \
    -Deos.evolver.test.res.apk="$TMPD/evolver_thumbs_res.apk" \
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
    -cp "$TMPD:$ROBO_JAR:$SETTINGS_R_JAR:$SETTINGS_CORE_JAR:$ANDROID_CURRENT" \
    org.junit.runner.JUnitCore \
    org.expressiveos.settings.fragments.quicksettings.EosQsStudioSyncInteropTest \
    org.expressiveos.settings.fragments.themes.VolumePanelStyleSettingsTest \
    org.expressiveos.settings.whatsnew.WhatsNewStateControllerTest \
    org.expressiveos.settings.utils.GooglePhotosImagePickerUriTest
