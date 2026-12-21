#!/usr/bin/env bash
# Supply an Android-compatible org.json JAR (e.g. android-json 0.0.20131108.vaadin1).
set -euo pipefail
json="$(realpath "${1:?Usage: bash tests/run-host.sh android-json.jar}")"
cd "$(dirname "${BASH_SOURCE[0]}")/.."
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
cp_sep=:
classes="$out"
if command -v cygpath >/dev/null; then
  cp_sep=';'
  json="$(cygpath -w "$json")"
  classes="$(cygpath -w "$out")"
fi
src=app/src/main/java/org/hologram/messenger
javac --release 8 -encoding UTF-8 -cp "$json" -d "$classes" \
  "$src/model/BotKeyboard.java" "$src/model/Poll.java" "$src/model/StickerAsset.java" "$src/tdlib/AuthCodeDelivery.java" \
  "$src/tdlib/MessageRequests.java" "$src/util/LegacyMp4Writer.java" "$src/util/RichHtml.java" "$src/util/RichPostText.java" \
  tests/AuthCodeDeliveryTest.java tests/LegacyMp4WriterTest.java tests/ProtocolFeaturesTest.java
java -cp "$classes$cp_sep$json" org.hologram.messenger.tdlib.AuthCodeDeliveryTest
java -cp "$classes$cp_sep$json" org.hologram.messenger.tdlib.ProtocolFeaturesTest
java -cp "$classes$cp_sep$json" org.hologram.messenger.util.LegacyMp4WriterTest
echo 'Host tests passed.'
