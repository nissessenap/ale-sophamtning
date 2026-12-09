#!/usr/bin/env bash
# Local dry run of release.yml's signing: hybrid PQC (v2 + v3.0 with K0, v3.2 with C_K1 + PQ_K1).
# Usage: scripts/sign-local.sh app-release-unsigned.apk out.apk
# Env (paths, aliases, passwords; read -s the passwords, never put them in argv):
#   K0_KS K0_ALIAS K0_PASS  CK1_KS CK1_ALIAS CK1_PASS  PQ_KS PQ_ALIAS PQ_PASS
#   LINEAGE_DIR (default: signing/ next to this script)  BT (default: $ANDROID_HOME/build-tools/37.0.0)
set -euo pipefail
[ $# -eq 2 ] || { sed -n '2,6p' "$0"; exit 2; }
IN=$1 OUT=$2
: "${K0_KS:?} ${K0_ALIAS:?} ${K0_PASS:?} ${CK1_KS:?} ${CK1_ALIAS:?} ${CK1_PASS:?} ${PQ_KS:?} ${PQ_ALIAS:?} ${PQ_PASS:?}"
export K0_PASS CK1_PASS PQ_PASS
LINEAGE_DIR=${LINEAGE_DIR:-$(dirname "$0")/../signing}
BT=${BT:-${ANDROID_HOME:?}/build-tools/37.0.0}
for f in "$BT/apksigner" "$LINEAGE_DIR/lineage-classical.bin" "$LINEAGE_DIR/lineage-pqc.bin"; do
  [ -e "$f" ] || { echo "missing: $f" >&2; exit 1; }
done

TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
"$BT/zipalign" -P 16 -f 4 "$IN" "$TMP/aligned.apk"
"$BT/apksigner" sign \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
  --ks "$K0_KS"  --ks-key-alias "$K0_ALIAS"  --ks-pass env:K0_PASS \
  --next-signer \
  --ks "$CK1_KS" --ks-key-alias "$CK1_ALIAS" --ks-pass env:CK1_PASS \
  --signer-lineage "$LINEAGE_DIR/lineage-classical.bin" --hybrid-signer-role classical \
  --next-signer \
  --ks "$PQ_KS"  --ks-key-alias "$PQ_ALIAS"  --ks-pass env:PQ_PASS \
  --signer-lineage "$LINEAGE_DIR/lineage-pqc.bin" --hybrid-signer-role pqc \
  --out "$OUT" "$TMP/aligned.apk"

"$BT/apksigner" verify -v --print-certs "$OUT" | tee "$TMP/certs.txt"
for s in 'v2 scheme (APK Signature Scheme v2)' 'v3 scheme (APK Signature Scheme v3)' 'v3.2 scheme (APK Signature Scheme v3.2)'; do
  grep -qF "Verified using $s: true" "$TMP/certs.txt" || { echo "FAIL: not verified using $s" >&2; exit 1; }
done
echo "OK: v2, v3 and v3.2 verified"
