#!/usr/bin/env bash
# HorseMaster のビルド（Gradle 不使用。Paper API に対して直接コンパイルする）
#
# 使い方:
#   bash build.sh
#
# 出力:
#   dist/HorseMaster-<version>.jar   （version は plugin.yml から読む）
#
# 必要なもの:
#   - JDK 21 以上（javac / jar）
#   - paper-api の jar 1個
#
# paper-api の場所は次の順で探す。どれか1つ用意すればよい:
#   1. 環境変数 PAPER_API に jar のフルパスを指定
#   2. 環境変数 PAPER_SERVER に Paper サーバーのディレクトリを指定
#      （その中の libraries/ 以下から paper-api を探す。一度サーバーを起動して展開済みであること）
#   3. このリポジトリ直下に libs/ を作り、paper-api の jar を置く
#
# paper-api が手元に無い場合は Maven リポジトリから取得できる:
#   https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/1.21.8-R0.1-SNAPSHOT/
#
# Towny の jar もコンパイル時だけ要る（同梱はしない。実行時は softdepend）:
#   1. 環境変数 TOWNY_JAR に jar のフルパスを指定
#   2. このリポジトリ直下に compile-libs/ を作り、Towny-*.jar を置く
#   本番 Main と同じ版（Towny 0.103.2.0）に合わせること

set -e

MODULE="horsemaster"
API_VERSION="1.21.8-R0.1-SNAPSHOT"

cd "$(dirname "$0")"
ROOT="$(pwd)"
OUT="$ROOT/$MODULE/out"
DIST="$ROOT/dist"

# --- クラスパス区切り文字（Windows は ; / それ以外は :）---
case "$(uname -s 2>/dev/null)" in
    CYGWIN*|MINGW*|MSYS*) SEP=';' ;;
    *)                    SEP=':' ;;
esac

# --- JDK の解決 ---
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
    JAVAC="$JAVA_HOME/bin/javac"
    JARCMD="$JAVA_HOME/bin/jar"
elif [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/javac.exe" ]; then
    JAVAC="$JAVA_HOME/bin/javac.exe"
    JARCMD="$JAVA_HOME/bin/jar.exe"
elif command -v javac >/dev/null 2>&1; then
    JAVAC="javac"
    JARCMD="jar"
else
    echo "ERROR: javac が見つからない。JDK 21 以上を入れるか JAVA_HOME を設定すること" >&2
    exit 1
fi

JAVAC_VER=$("$JAVAC" -version 2>&1 | grep -oE '[0-9]+' | head -1)
if [ -n "$JAVAC_VER" ] && [ "$JAVAC_VER" -lt 21 ]; then
    echo "ERROR: javac が Java $JAVAC_VER。21 以上が必要（Paper 1.21.8 の要件）" >&2
    exit 1
fi

# --- paper-api の解決 ---
CP=""
if [ -n "$PAPER_API" ]; then
    [ -f "$PAPER_API" ] || { echo "ERROR: PAPER_API のファイルが無い: $PAPER_API" >&2; exit 1; }
    CP="$PAPER_API"
    echo "== paper-api: \$PAPER_API"
elif [ -n "$PAPER_SERVER" ] && [ -d "$PAPER_SERVER/libraries" ]; then
    # サーバー同梱ライブラリ全部をクラスパスに入れる（paper-api とその依存を一括で解決できる）
    CP=$(find "$PAPER_SERVER/libraries" -name '*.jar' | tr '\n' "$SEP")
    [ -n "$CP" ] || { echo "ERROR: \$PAPER_SERVER/libraries に jar が無い（サーバーを一度起動して展開すること）" >&2; exit 1; }
    echo "== paper-api: \$PAPER_SERVER/libraries"
elif [ -d "$ROOT/libs" ] && [ -n "$(find "$ROOT/libs" -name '*.jar' 2>/dev/null)" ]; then
    CP=$(find "$ROOT/libs" -name '*.jar' | tr '\n' "$SEP")
    echo "== paper-api: ./libs"
else
    cat >&2 <<MSG
ERROR: paper-api が見つからない。次のいずれかを用意すること:

  1) export PAPER_API=/path/to/paper-api-$API_VERSION.jar
  2) export PAPER_SERVER=/path/to/paper-server      # libraries/ を展開済みのサーバー
  3) mkdir libs && cp paper-api-$API_VERSION.jar libs/

paper-api は下記から取得できる:
  https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/$API_VERSION/
MSG
    exit 1
fi

# --- Towny（コンパイル時のみ）の解決 ---
if [ -n "$TOWNY_JAR" ]; then
    [ -f "$TOWNY_JAR" ] || { echo "ERROR: TOWNY_JAR のファイルが無い: $TOWNY_JAR" >&2; exit 1; }
else
    TOWNY_JAR=$(find "$ROOT/compile-libs" -name 'Towny-*.jar' 2>/dev/null | sort | tail -1)
    [ -n "$TOWNY_JAR" ] || { echo "ERROR: Towny の jar が無い。TOWNY_JAR を指定するか compile-libs/ に置くこと" >&2; exit 1; }
fi
echo "== towny: $TOWNY_JAR"
CP="$CP$SEP$TOWNY_JAR"

# --- コンパイル ---
[ -d "$ROOT/$MODULE/src" ] || { echo "ERROR: $MODULE/src が無い" >&2; exit 1; }
rm -rf "$OUT"
mkdir -p "$OUT" "$DIST"

echo "== compile: $MODULE/src"
"$JAVAC" -encoding UTF-8 --release 21 -cp "$CP" -d "$OUT" \
    $(find "$ROOT/$MODULE/src" -name '*.java')

# --- resources を同梱 ---
cp -r "$ROOT/$MODULE/resources/." "$OUT/"

# --- jar 化（名前は plugin.yml の name/version から）---
PLUGIN_YML="$ROOT/$MODULE/resources/plugin.yml"
NAME=$(grep -E '^name:'    "$PLUGIN_YML" | head -1 | awk '{print $2}' | tr -d "'\"\r")
VER=$( grep -E '^version:' "$PLUGIN_YML" | head -1 | awk '{print $2}' | tr -d "'\"\r")
JARFILE="$DIST/$NAME-$VER.jar"

"$JARCMD" cf "$JARFILE" -C "$OUT" .
echo "== built: $JARFILE"
echo "OK"
