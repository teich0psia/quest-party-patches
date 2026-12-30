#!/usr/bin/env bash
# Runs the party logic on the desktop JVM against a mock server. Scenarios run in parallel.
# Needs JAVA_HOME, NODE_MODULES (a folder with the "ws" package) and ANDROID_JSON_JAR (org.json for the JVM).
set -euo pipefail
cd "$(dirname "$0")"
work=$(mktemp -d); trap 'rm -rf "$work"; kill $(jobs -p) 2>/dev/null || true' EXIT
cp mock-server.mjs "$work/"; ln -s "$NODE_MODULES" "$work/node_modules"
src=../extensions/extension/src/main/java/app/questparty/extension
"$JAVA_HOME/bin/javac" -encoding UTF-8 -cp "$ANDROID_JSON_JAR" -d "$work/classes" $src/net/*.java $src/teleparty/*.java $src/disney/VideoIds.java \
  PartyTest.java app/questparty/extension/disney/VideoIdsTest.java
"$JAVA_HOME/bin/java" -Xmx64m -cp "$work/classes:$ANDROID_JSON_JAR" app.questparty.extension.disney.VideoIdsTest
port=18741; pids=()
for scenario in links basic episodes network ads headset races latency resume adhold; do
  port=$((port + 1))
  node "$work/mock-server.mjs" $port $([ $scenario = latency ] && echo 350) & 
  (sleep 0.7; "$JAVA_HOME/bin/java" -Xmx96m -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$work/classes:$ANDROID_JSON_JAR" PartyTest ws://127.0.0.1:$port $scenario > "$work/$scenario.log" 2>&1) &
  pids+=("$!:$scenario")
done
failed=0
for entry in "${pids[@]}"; do
  wait "${entry%%:*}" || failed=1
  echo "== ${entry##*:}"; cat "$work/${entry##*:}.log"
done
exit $failed
