#!/usr/bin/env bash
# Build + test + package the DND Cleaner BiglyBT plugin.
# Requires a JDK 21 (javac/java/jar on PATH). Downloads the BiglyBT API jar if absent.
# The plugin classes are compiled with --release 8 so the jar loads on BiglyBT's
# bundled Java 8 runtime (BiglyBT itself is Java 8 bytecode). Tests run on the host JDK.
set -euo pipefail
cd "$(dirname "$0")"

VERSION=$(grep '^plugin.version=' plugin.properties | cut -d= -f2 | tr -d '\r')
BIGLYBT_JAR=${BIGLYBT_JAR:-BiglyBT.jar}
BIGLYBT_URL=${BIGLYBT_URL:-https://github.com/BiglySoftware/BiglyBT/releases/download/v4.1.0.0/GitHub_BiglyBT.jar}

if [ ! -f "$BIGLYBT_JAR" ]; then
  echo ">> Downloading BiglyBT API jar ..."
  curl -fsSL -o "$BIGLYBT_JAR" "$BIGLYBT_URL"
fi

rm -rf build
mkdir -p build/classes build/test build/jar

echo ">> Compiling plugin (targeting Java 8 to match BiglyBT's runtime) ..."
javac --release 8 -encoding UTF-8 -cp "$BIGLYBT_JAR" -d build/classes io/github/amail80/dndcleaner/*.java

echo ">> Compiling tests ..."
javac -encoding UTF-8 -cp "$BIGLYBT_JAR:build/classes" -d build/test test/*.java

echo ">> Running tests ..."
java -cp "build/classes:build/test" DndFsTest
java -cp "$BIGLYBT_JAR:build/classes:build/test" PluginIT
java -cp "$BIGLYBT_JAR:build/classes:build/test" FullIT

echo ">> Packaging jar ..."
cp -r build/classes/* build/jar/
cp plugin.properties build/jar/
mkdir -p build/jar/io/github/amail80/dndcleaner/messages
cp io/github/amail80/dndcleaner/messages/*.properties build/jar/io/github/amail80/dndcleaner/messages/
( cd build/jar && jar cf "../../dndcleaner_${VERSION}.jar" . )

echo ">> Built dndcleaner_${VERSION}.jar"
