#!/bin/sh
# Пересобрать files/mods/lrtactical-*-bf1.jar из апстримного jar-а с Modrinth.
# Зачем -- см. комментарий в PatchLrTactical.java.
set -eu
cd "$(dirname "$0")/.."

UPSTREAM_URL=${UPSTREAM_URL:-https://cdn.modrinth.com/data/8hZjfq1y/versions/cTxYuDdW/lrtactical-1.21.1-0.4.1.jar}
OUT=files/mods/lrtactical-1.21.1-0.4.1-bf1.jar
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

ASM=9.8
for a in asm asm-tree; do
    curl -sfL -o "$WORK/$a.jar" "https://repo1.maven.org/maven2/org/ow2/asm/$a/$ASM/$a-$ASM.jar"
done
CP="$WORK/asm.jar:$WORK/asm-tree.jar"

curl -sfL -o "$WORK/upstream.jar" "$UPSTREAM_URL"
javac -cp "$CP" -d "$WORK" scripts/PatchLrTactical.java
java -cp "$CP:$WORK" PatchLrTactical "$WORK/upstream.jar" "$OUT"
