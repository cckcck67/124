#!/bin/bash
# 雲端環境沒有 Android SDK 時的快速檢查:編譯全部主程式(Kotlin 1.9 語法)+ 跑純計算的測試。
# 用法:tools/localcheck/check.sh [工作資料夾](第一次會下載約 145MB,之後約 30 秒)
# 不能代替 CI:資源、Manifest、StartupTest 只有 GitHub 會檢查
set -u
HERE=$(cd "$(dirname "$0")" && pwd); SRC=$HERE/../../app/src; T=com/cck/vrweb
W=${1:-${TMPDIR:-/tmp}/localcheck}; mkdir -p "$W"; cd "$W" || exit 1
L=$(ls -d /opt/gradle-*/lib | head -1); M=https://repo.maven.apache.org/maven2
get() { [ -s "$1" ] || { curl -fsSL -o "$1.part" "$2" && mv "$1.part" "$1"; } || { echo "下載失敗:$2"; exit 1; }; }
get android-all.jar $M/org/robolectric/android-all/11-robolectric-6757853/android-all-11-robolectric-6757853.jar
get Tts.kt https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/master/sherpa-onnx/kotlin-api/Tts.kt
cp "$HERE/Stubs.kt.txt" Stubs.kt
STD=$(ls $L/kotlin-stdlib-2*.jar); JU=$(ls $L/junit-4*.jar):$(ls $L/hamcrest-core-*.jar)
CP=$(ls $L/kotlin-compiler-embeddable-*.jar $L/kotlin-stdlib-*.jar $L/kotlin-script-runtime-*.jar $L/kotlin-reflect-*.jar $L/kotlin-daemon-embeddable-*.jar $L/trove4j-*.jar $L/annotations-*.jar $L/kotlinx-coroutines-core-jvm-*.jar | tr '\n' ':')
K="java -cp $CP org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -jvm-target 17"
rm -rf app test
( $K -language-version 1.9 -cp android-all.jar:$STD -d app Stubs.kt Tts.kt $SRC/main/java/$T/*.kt > app.log 2>&1 && echo "主程式:編譯通過" || { echo "主程式:有錯"; grep "error:" -A2 app.log | head -40; } ) &
( $K -cp android-all.jar:$STD:$JU -d test $SRC/main/java/$T/{VideoFormat,VrRenderer,VrMenu,Hud,StereoBoost,StereoDepth,PseudoDepth,CalibArt,RemoteKeys}.kt $SRC/test/java/$T/{VideoFormat,StereoBoost,PseudoDepth,RemoteKeys}Test.kt > test.log 2>&1 || grep "error:" -A2 test.log | head -20
  java -cp test:$STD:$JU org.junit.runner.JUnitCore com.cck.vrweb.VideoFormatTest com.cck.vrweb.StereoBoostTest com.cck.vrweb.PseudoDepthTest com.cck.vrweb.RemoteKeysTest 2>&1 | grep -v "^Picked\|^	at" | tail -8 ) &
wait
