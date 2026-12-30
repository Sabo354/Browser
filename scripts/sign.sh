#!/usr/bin/env bash
# Signiert eine APK mit dem privaten Schlüssel und prüft das Ergebnis.
# Aufruf: KEYSTORE_FILE=… KEYSTORE_PASSWORD=… scripts/sign.sh unsigniert.apk fertig.apk
set -euo pipefail
cd "$(dirname "$0")/.."
in=$1 out=$2
# Fingerabdruck des erlaubten Zertifikats (öffentlich). Ein anderer Schlüssel würde Updates unmöglich machen.
expected=a1ee0e49a9e995f8412ecfc515fa35d4678d1ab473529be26cc91290f0704501
tools=$(ls -d "$ANDROID_HOME"/build-tools/*/ | grep -v -- '-rc' | sort -V | tail -1)

# lineage.bin beweist den Wechsel vom alten Debug-Schlüssel (bis 0.2) zum privaten Schlüssel.
# Der alte Schlüssel hat darin kein Recht mehr, Updates zu liefern.
"$tools/apksigner" sign \
  --ks "$KEYSTORE_FILE" --ks-pass env:KEYSTORE_PASSWORD --ks-key-alias spule \
  --lineage signing/lineage.bin --rotation-min-sdk-version 28 \
  --v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true --v4-signing-enabled false \
  --out "$out" "$in"

info=$("$tools/apksigner" verify --verbose --print-certs "$out")
grep -q "certificate SHA-256 digest: $expected" <<<"$info" || { echo "Falscher Schlüssel" >&2; exit 1; }
if grep -q "CN=Android Debug" <<<"$info"; then echo "Noch mit dem Debug-Schlüssel signiert" >&2; exit 1; fi
"$tools/zipalign" -c -P 16 4 "$out"
echo "Signiert und geprüft: $out"
