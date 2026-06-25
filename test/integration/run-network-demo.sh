#!/usr/bin/env bash
#
# Opt-in live NETWORK demo for reviewers (see test/integration/NetworkDemoIT.java).
#
# Proves, against REAL torrents in a REAL headless BiglyBT core, that DND Cleaner
# leaves seeding torrents' dnd folders alone by default and removes EVERY one of them
# once "Also clean while seeding" (clean_while_running) is enabled.
#
# Requirements:
#   * the FULL BiglyBT application jar (not the API jar)  -> set BIGLYBT_JAR=/path/to/BiglyBT.jar
#   * a JDK (javac/java) on PATH
#   * network access to archive.org
#   * the plugin already built:  bash build.sh   (produces dndcleaner_1.0.jar)
#
# Usage:
#   BIGLYBT_JAR=/path/to/BiglyBT.jar test/integration/run-network-demo.sh
#
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
JAR="${BIGLYBT_JAR:-$ROOT/BiglyBT.jar}"

[ -f "$JAR" ] || { echo "ERROR: set BIGLYBT_JAR to the full BiglyBT application jar (got: $JAR)"; exit 1; }
[ -f "$ROOT/dndcleaner_1.0.jar" ] || { echo "ERROR: build the plugin first:  bash build.sh"; exit 1; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
cd "$WORK"

echo "Fetching real torrents from the Internet Archive..."
curl -fsSL -o julius.torrent "https://archive.org/download/julius-1.7.0/julius-1.7.0_archive.torrent"
curl -fsSL -o car.torrent    "https://archive.org/download/CARSetup64/CARSetup64_archive.torrent"
curl -fsSL -o rpcs3.torrent  "https://archive.org/download/rpcs3-v0.0.34-17172-24655fd9_linux64/rpcs3-v0.0.34-17172-24655fd9_linux64_archive.torrent"

mkdir -p home/plugins/dndcleaner
cp "$ROOT/dndcleaner_1.0.jar" home/plugins/dndcleaner/

echo "Compiling NetworkDemoIT..."
javac -cp "$JAR" -d out_nd "$ROOT/test/integration/NetworkDemoIT.java"

echo "Running (boots a real BiglyBT core)..."
java -Djava.awt.headless=true \
     -Dazureus.config.path=home/ -Dazureus.install.path=home/ -Dazureus.doc.path=home/ \
     -cp "$JAR:out_nd" NetworkDemoIT julius.torrent car.torrent rpcs3.torrent
