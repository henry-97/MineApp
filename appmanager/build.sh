#!/usr/bin/env bash
# 构建独立的 App Manager APK —— 不依赖 Gradle、不依赖 Android Studio。
# 只用到 JDK、Android SDK build-tools（含内置 R8）和 python3。
#
# 可用环境变量覆盖：
#   ANDROID_SDK           Android SDK 根目录（默认 $ANDROID_HOME）
#   ANDROID_BUILD_TOOLS   build-tools 版本号（默认 35.0.0）
#   ANDROID_PLATFORM      platforms 目录名（默认 android-35）
#   JAVA_HOME             JDK 根目录（不设就用 PATH 里的 java/javac）
#   PYTHON                解释器（默认 python3）
#   KEYSTORE / KS_PASS / KEY_ALIAS / KEY_PASS   签名相关
# 也可以把上面这些写进 appmanager/local.env（该文件不进仓库）。
set -euo pipefail

# 发行版本
#   main  → com.henry.appmanager        经典版（纯 ADB，零 Shizuku JAR、零原生 .so）
#   multi → com.henry.appmanager.multi  多通道版（ADB + Shizuku + Root，零原生 .so）
EDITION="${1:-${EDITION:-main}}"
case "$EDITION" in
  main)  RENAME_PKG=""                           ; APK_NAME="app-manager.apk" ;;
  multi) RENAME_PKG="com.henry.appmanager.multi" ; APK_NAME="app-manager-multi.apk" ;;
  next|mig1|mig2)
    echo "错误：$EDITION 属于已停用的“换包名”发布方式。" >&2
    echo "      请用 main（经典版）或 multi（多通道版），只递增 versionCode。" >&2
    exit 2 ;;
  *) echo "未知版本：$EDITION（可用 main / multi）" >&2; exit 1 ;;
esac

BASE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if command -v cygpath >/dev/null 2>&1; then
  BASE="$(cygpath -m "$BASE")"
fi
OUT="$BASE/out"
BUILD="$BASE/build"

if [ -f "$BASE/local.env" ]; then . "$BASE/local.env"; fi

PYTHON="${PYTHON:-python3}"
ANDROID_SDK="${ANDROID_SDK:-${ANDROID_HOME:-}}"
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-35.0.0}"
PLATFORM_NAME="${ANDROID_PLATFORM:-android-35}"

BT="$ANDROID_SDK/build-tools/$BUILD_TOOLS"
PLATFORM="$ANDROID_SDK/platforms/$PLATFORM_NAME/android.jar"

KEYSTORE="${KEYSTORE:-$BASE/release.keystore}"
KS_PASS="${KS_PASS:-android}"
KEY_PASS="${KEY_PASS:-$KS_PASS}"
KEY_ALIAS="${KEY_ALIAS:-appmanager}"

JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
KEYTOOL="${JAVA_HOME:+$JAVA_HOME/bin/}keytool"

[ -n "$ANDROID_SDK" ] || { echo "请设置 ANDROID_SDK（Android SDK 根目录）"; exit 1; }
[ -f "$PLATFORM" ] || { echo "找不到 $PLATFORM"; exit 1; }
[ -x "$BT/aapt2" ] || [ -x "$BT/aapt2.exe" ] || { echo "找不到 $BT/aapt2"; exit 1; }

if [ ! -f "$KEYSTORE" ]; then
  echo "== 生成签名密钥 $KEYSTORE =="
  "$KEYTOOL" -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 \
    -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KEY_PASS" \
    -dname "CN=App Manager, OU=Dev, O=Local, L=Local, S=Local, C=CN"
fi

rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$BUILD/stage_res" "$BUILD/stage_assets" "$OUT"

# 仅拷贝必要的手写静态资源（values / xml），杜绝旧版废弃/重复 PNG 混入 APK
cp -r "$BASE/res/values" "$BUILD/stage_res/values"
if [ -d "$BASE/res/values-night" ]; then
  cp -r "$BASE/res/values-night" "$BUILD/stage_res/values-night"
fi
cp -r "$BASE/res/xml" "$BUILD/stage_res/xml"

echo "== 0. 生成清单、精简前端与无损 WebP 图标 =="
# 🔴 gen_manifest.py 必须排第一：gen_assets.py 要从 AndroidManifest.xml 读版本号注入前端
"$PYTHON" "$BASE/tools/gen_manifest.py" "$EDITION"
"$PYTHON" "$BASE/tools/gen_assets.py" "$EDITION" --assets-out "$BUILD/stage_assets" --gen-out "$BUILD/gen"
"$PYTHON" "$BASE/tools/gen_icon.py" --res-out "$BUILD/stage_res" --assets-out "$BUILD/stage_assets"

echo "== 0.5 检查 JS 接口注解（漏一个就会「操作失败且无日志」） =="
"$PYTHON" "$BASE/tools/check_js_iface.py"

echo "== 1. aapt2 compile =="
"$BT/aapt2" compile --dir "$BUILD/stage_res" -o "$BUILD/res.zip"

echo "== 2. aapt2 link =="
LINK_EXTRA=()
if [ -n "$RENAME_PKG" ]; then
  LINK_EXTRA=(--rename-manifest-package "$RENAME_PKG")
fi

"$BT/aapt2" link -o "$BUILD/base.apk" \
  -I "$PLATFORM" \
  --manifest "$BASE/src/AndroidManifest.xml" \
  -R "$BUILD/res.zip" \
  -A "$BUILD/stage_assets" \
  --java "$BUILD/gen" \
  ${LINK_EXTRA[@]+"${LINK_EXTRA[@]}"} \
  --auto-add-overlay

"$BT/aapt2" optimize \
  --shorten-resource-paths \
  --collapse-resource-names \
  --deduplicate-entry-values \
  -o "$BUILD/base_opt.apk" "$BUILD/base.apk"

echo "== 3. javac =="
# 仅编译期框架 stub（如 IPackageDeleteObserver2）：通过 javac -classpath 与 R8 --lib 提供类型，
# 绝不打进 classes.dex，运行时直接解析系统 bootclasspath。
CP_SEP=":"
if command -v cygpath >/dev/null 2>&1; then
  CP_SEP=";"
fi
R8_EXTRA_LIBS=()
EXTRA_CP=""
if [ -d "$BASE/src/java-compile-only" ]; then
  find "$BASE/src/java-compile-only" -name "*.java" > "$BUILD/compile_only_sources.txt"
  if [ -s "$BUILD/compile_only_sources.txt" ]; then
    mkdir -p "$BUILD/compile_only_classes"
    "$JAVAC" -source 8 -target 8 -encoding UTF-8 \
      -bootclasspath "$PLATFORM" \
      -d "$BUILD/compile_only_classes" \
      @"$BUILD/compile_only_sources.txt"
    EXTRA_CP="$BUILD/compile_only_classes"
    R8_EXTRA_LIBS=(--lib "$BUILD/compile_only_classes")
  fi
fi

# 剔除已废弃的跨包迁移类（Migrate / ApkPkg / ApkProvider）
find "$BASE/src/java" -name "*.java" \
  | grep -v '/Migrate\.java$' \
  | grep -v '/ApkPkg\.java$' \
  | grep -v '/ApkProvider\.java$' > "$BUILD/sources.txt"

CP_ARGS=()
R8_EXTRA_JARS=()
if [ "$EDITION" = "main" ]; then
  # 经典版彻底不引入 Shizuku JAR 与 Root/Shizuku 真实现
  grep -v '/RootShell\.java$' "$BUILD/sources.txt" \
    | grep -v '/ShizukuShell\.java$' > "$BUILD/sources.base.txt"
  mv "$BUILD/sources.base.txt" "$BUILD/sources.txt"
  find "$BASE/src/java-stub" -name "*.java" >> "$BUILD/sources.txt"
  if [ -n "$EXTRA_CP" ]; then
    CP_ARGS=(-classpath "$EXTRA_CP")
  fi
  echo "   classic build: Root/Shizuku stubbed; 0 Shizuku JARs; 0 native .so"
else
  # 多通道版引入 Shizuku 客户端三件套（由 R8 树摇剔除未用类）
  SHIZUKU_CP="$BASE/libs/shizuku-api.jar${CP_SEP}$BASE/libs/shizuku-provider.jar${CP_SEP}$BASE/libs/shizuku-aidl.jar"
  if [ -n "$EXTRA_CP" ]; then
    SHIZUKU_CP="${EXTRA_CP}${CP_SEP}${SHIZUKU_CP}"
  fi
  CP_ARGS=(-classpath "$SHIZUKU_CP")
  R8_EXTRA_JARS=("$BASE/libs/shizuku-api.jar" "$BASE/libs/shizuku-provider.jar" "$BASE/libs/shizuku-aidl.jar")
  echo "   multi build: Shizuku JARs enabled (R8-shrunk); 0 native .so"
fi
find "$BUILD/gen" -name "*.java" >> "$BUILD/sources.txt"

"$JAVAC" -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$PLATFORM" \
  ${CP_ARGS[@]+"${CP_ARGS[@]}"} \
  -d "$BUILD/classes" \
  @"$BUILD/sources.txt"

echo "== 4. R8 全程序裁剪与优化 =="
find "$BUILD/classes" -name "*.class" > "$BUILD/classlist.txt"
"$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 \
  --release --min-api 26 \
  --lib "$PLATFORM" \
  ${R8_EXTRA_LIBS[@]+"${R8_EXTRA_LIBS[@]}"} \
  --pg-conf "$BASE/proguard-rules.pro" \
  --pg-map-output "$BUILD/mapping-$EDITION.txt" \
  --output "$BUILD/dex" \
  @"$BUILD/classlist.txt" \
  ${R8_EXTRA_JARS[@]+"${R8_EXTRA_JARS[@]}"}

echo "== 5. package (Zopfli/Deflate + resources.arsc/WebP STORED) =="
# 无线配对已重构为纯 Java TLS 1.3（PairTls.java），不再打包 554 KB libpairtls.so
"$PYTHON" "$BASE/tools/repack_apk.py" "$BUILD/base_opt.apk" "$BUILD/dex/classes.dex" "$BUILD/unsigned.apk"

echo "== 6. zipalign =="
"$BT/zipalign" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

echo "== 7. sign =="
"$JAVA" -jar "$BT/lib/apksigner.jar" sign \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" \
  --key-pass "pass:$KEY_PASS" --ks-key-alias "$KEY_ALIAS" \
  --out "$OUT/$APK_NAME" "$BUILD/aligned.apk"

"$JAVA" -jar "$BT/lib/apksigner.jar" verify "$OUT/$APK_NAME"

echo "OK: $OUT/$APK_NAME  (edition=$EDITION)"
ls -lh "$OUT/$APK_NAME"
