#!/usr/bin/env bash
set -euo pipefail

# One-click release publisher for AdbBridge -> Cloudflare Workers + R2.
# Supports automatic ABDIFF1 binary incremental patch generation against recent cached releases.
# Loads credentials from ~/.config/adb-bridge/updates.env (never stored in Git).

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="${ADB_BRIDGE_UPDATE_ENV_FILE:-$HOME/.config/adb-bridge/updates.env}"
HISTORY_DIR="${ADB_BRIDGE_RELEASE_CACHE_DIR:-$HOME/.cache/adb-bridge-releases}"

if [[ -f "$ENV_FILE" ]]; then
  # shellcheck disable=SC1090
  source "$ENV_FILE"
fi

BASE_URL="${ADB_BRIDGE_UPDATE_BASE_URL:-https://adbbridge.update.573105.xyz}"
BASE_URL="${BASE_URL%/}"
UPLOAD_TOKEN="${ADB_BRIDGE_UPDATE_UPLOAD_TOKEN:-}"

NOTES=""
NOTES_FILE=""
FORCE_UPDATE="false"
MIN_SUPPORTED_CODE="1"
SKIP_BUILD="false"
ENABLE_PATCHES="true"
MAX_PATCHES="3"
APK_PATH="$ROOT_DIR/app/build/outputs/apk/release/app-release.apk"

usage() {
  cat <<'EOF'
Usage: ./scripts/publish_release.sh [options]

Options:
  --notes "<text>"       Release notes text shown in the Android update dialog
  --notes-file <path>    Read release notes from a file
  --force                Mark this release as a mandatory forced update
  --min-code <int>       Set minSupportedVersionCode (clients below this are forced to update)
  --skip-build           Skip Gradle test/assemble and use an existing APK
  --apk <path>           Path to release APK (default: app/build/outputs/apk/release/app-release.apk)
  --max-patches <int>    Generate incremental ABDIFF1 patches for up to N recent releases (default: 3)
  --no-patch             Disable incremental patch generation for this publish
  -h, --help             Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --notes)
      NOTES="$2"
      shift 2
      ;;
    --notes-file)
      NOTES_FILE="$2"
      shift 2
      ;;
    --force)
      FORCE_UPDATE="true"
      shift
      ;;
    --min-code)
      MIN_SUPPORTED_CODE="$2"
      shift 2
      ;;
    --skip-build)
      SKIP_BUILD="true"
      shift
      ;;
    --apk)
      APK_PATH="$2"
      shift 2
      ;;
    --max-patches)
      MAX_PATCHES="$2"
      shift 2
      ;;
    --no-patch)
      ENABLE_PATCHES="false"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

if [[ -z "$UPLOAD_TOKEN" ]]; then
  echo "Error: ADB_BRIDGE_UPDATE_UPLOAD_TOKEN is not set (checked $ENV_FILE)." >&2
  exit 1
fi

if [[ -n "$NOTES_FILE" ]]; then
  NOTES="$(cat "$NOTES_FILE")"
fi

if [[ -n "${ADB_BRIDGE_JAVA_HOME:-}" ]]; then
  export JAVA_HOME="$ADB_BRIDGE_JAVA_HOME"
elif [[ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi

if [[ "$SKIP_BUILD" != "true" ]]; then
  echo "==> Running unit tests and assembling release APK..."
  (cd "$ROOT_DIR" && ./gradlew testReleaseUnitTest assembleRelease --no-daemon)
fi

if [[ ! -f "$APK_PATH" ]]; then
  echo "Error: APK not found at $APK_PATH" >&2
  exit 1
fi

# Verify APK is signed with formal release certificate (not Android Debug)
CERT_INFO="$(LC_ALL=C "${JAVA_HOME:+$JAVA_HOME/bin/}keytool" -printcert -jarfile "$APK_PATH" 2>&1 || true)"
if echo "$CERT_INFO" | grep -q "CN=Android Debug"; then
  echo "Error: APK is signed with Android Debug keystore! Check local.properties release signing keys." >&2
  exit 1
fi
SIGNER_OWNER="$(echo "$CERT_INFO" | grep -m1 'Owner:' || true)"
echo "==> Verified release signature: ${SIGNER_OWNER:-OK}"

VERSION_CODE="$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=.*[^0-9]([0-9]+)[[:space:]]*$/\1/p' "$ROOT_DIR/app/build.gradle.kts" | head -n1)"
VERSION_NAME="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=.*"([^"]+)"[[:space:]]*$/\1/p' "$ROOT_DIR/app/build.gradle.kts" | head -n1)"

if [[ -z "$VERSION_CODE" || -z "$VERSION_NAME" ]]; then
  echo "Error: Failed to parse versionCode/versionName from app/build.gradle.kts" >&2
  exit 1
fi

if [[ -z "$NOTES" ]]; then
  NOTES="AdbBridge v${VERSION_NAME} 常规优化与稳定性提升。"
fi

APK_FILENAME="adb-bridge-v${VERSION_NAME}.apk"
SIZE_BYTES="$(stat -f%z "$APK_PATH" 2>/dev/null || stat -c%s "$APK_PATH")"
SHA256="$(shasum -a 256 "$APK_PATH" | awk '{print $1}')"
PUBLISHED_AT="$(date -u +"%Y-%m-%dT%H:%M:%SZ")"
DOWNLOAD_URL="${BASE_URL}/adb-bridge/${APK_FILENAME}"

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

mkdir -p "$HISTORY_DIR"
PATCHES_JSON="$TMP_DIR/patches.json"
printf '[]\n' > "$PATCHES_JSON"

if [[ "$ENABLE_PATCHES" == "true" && -f "$ROOT_DIR/scripts/abdiff.py" && "$MAX_PATCHES" -gt 0 ]]; then
  echo "==> Generating ABDIFF1 incremental patches from cached releases ($HISTORY_DIR)..."
  python3 - "$ROOT_DIR/scripts/abdiff.py" "$HISTORY_DIR" "$APK_PATH" \
    "$VERSION_CODE" "$SIZE_BYTES" "$BASE_URL" "$MAX_PATCHES" "$TMP_DIR" "$PATCHES_JSON" <<'PY'
import glob, hashlib, json, os, subprocess, sys

abdiff_py, hist_dir, new_apk, new_code_s, new_size_s, base_url, max_p_s, tmp_dir, out_json = sys.argv[1:]
new_code = int(new_code_s)
new_size = int(new_size_s)
max_p = int(max_p_s)

candidates = []
for meta_path in glob.glob(os.path.join(hist_dir, "*.meta.json")):
    try:
        meta = json.load(open(meta_path, encoding="utf-8"))
        fc = int(meta["versionCode"])
        old_apk = os.path.join(hist_dir, meta["apkFile"])
        if fc < new_code and os.path.isfile(old_apk):
            candidates.append((fc, meta, old_apk))
    except Exception:
        continue

candidates.sort(key=lambda x: x[0], reverse=True)
patches = []
for fc, meta, old_apk in candidates[:max_p]:
    old_sha = hashlib.sha256(open(old_apk, "rb").read()).hexdigest()
    patch_name = f"patch-{fc}-to-{new_code}.abdiff"
    patch_path = os.path.join(tmp_dir, patch_name)
    res = subprocess.run([sys.executable, abdiff_py, "diff", old_apk, new_apk, patch_path], capture_output=True, text=True)
    if res.returncode != 0:
        print(f"    [skip] code {fc} -> {new_code}: {res.stderr.strip()}")
        continue
    patch_size = os.path.getsize(patch_path)
    if patch_size >= new_size * 0.75:
        print(f"    [skip] {patch_name} too large ({patch_size} >= 75% of {new_size})")
        os.remove(patch_path)
        continue
    patch_sha = hashlib.sha256(open(patch_path, "rb").read()).hexdigest()
    print(f"    [ok]   {res.stdout.strip()}")
    patches.append({
        "fromVersionCode": fc,
        "fromVersionName": meta.get("versionName", ""),
        "fromSha256": old_sha,
        "patchFilename": patch_name,
        "patchUrl": f"{base_url}/adb-bridge/{patch_name}",
        "sizeBytes": patch_size,
        "sha256": patch_sha,
    })

with open(out_json, "w", encoding="utf-8") as f:
    json.dump(patches, f, ensure_ascii=False, indent=2)
PY
fi

# Build SHA256SUMS including full APK + any generated patches
{
  printf '%s  %s\n' "$SHA256" "$APK_FILENAME"
  python3 - "$PATCHES_JSON" <<'PY'
import json, sys
for p in json.load(open(sys.argv[1], encoding="utf-8")):
    print(f"{p['sha256']}  {p['patchFilename']}")
PY
} > "$TMP_DIR/SHA256SUMS"

python3 - "$TMP_DIR/latest.json" \
  "$VERSION_CODE" "$VERSION_NAME" "$MIN_SUPPORTED_CODE" "$FORCE_UPDATE" \
  "$PUBLISHED_AT" "$APK_FILENAME" "$DOWNLOAD_URL" "$SIZE_BYTES" "$SHA256" "$NOTES" "$PATCHES_JSON" <<'PY'
import json, sys

out_path = sys.argv[1]
patches = json.load(open(sys.argv[12], encoding="utf-8"))
payload = {
    "app": "adb-bridge",
    "versionCode": int(sys.argv[2]),
    "versionName": sys.argv[3],
    "minSupportedVersionCode": int(sys.argv[4]),
    "forceUpdate": sys.argv[5].lower() == "true",
    "publishedAt": sys.argv[6],
    "apkFilename": sys.argv[7],
    "downloadUrl": sys.argv[8],
    "sizeBytes": int(sys.argv[9]),
    "sha256": sys.argv[10],
    "releaseNotes": sys.argv[11],
    "patches": patches,
}
with open(out_path, "w", encoding="utf-8") as f:
    json.dump(payload, f, ensure_ascii=False, indent=2)
    f.write("\n")
PY

echo "==> Release metadata:"
echo "    versionName : v${VERSION_NAME} (code ${VERSION_CODE})"
echo "    apkFilename : ${APK_FILENAME}"
echo "    sizeBytes   : ${SIZE_BYTES}"
echo "    sha256      : ${SHA256}"
echo "    forceUpdate : ${FORCE_UPDATE} (minSupportedVersionCode=${MIN_SUPPORTED_CODE})"

upload_object() {
  local key="$1"
  local file="$2"
  local ctype="$3"
  echo "==> Uploading ${key} ..."
  curl --fail-with-body -sS -X PUT \
    -H "Authorization: Bearer ${UPLOAD_TOKEN}" \
    -H "Content-Type: ${ctype}" \
    --data-binary "@${file}" \
    "${BASE_URL}/${key}"
  echo ""
}

# Upload immutable patches and APK first, then SHA256SUMS, then latest.json last (atomic!)
while IFS= read -r patch_file; do
  [[ -z "$patch_file" ]] && continue
  upload_object "adb-bridge/${patch_file}" "$TMP_DIR/${patch_file}" "application/octet-stream"
done < <(python3 - "$PATCHES_JSON" <<'PY'
import json, sys
for p in json.load(open(sys.argv[1], encoding="utf-8")):
    print(p["patchFilename"])
PY
)

upload_object "adb-bridge/${APK_FILENAME}" "$APK_PATH" "application/vnd.android.package-archive"
upload_object "adb-bridge/SHA256SUMS" "$TMP_DIR/SHA256SUMS" "text/plain; charset=utf-8"
upload_object "adb-bridge/latest.json" "$TMP_DIR/latest.json" "application/json; charset=utf-8"

echo "==> Verifying live Cloudflare endpoints..."
REMOTE_JSON="$(curl --fail-with-body -sS -H "Cache-Control: no-cache" "${BASE_URL}/adb-bridge/latest.json")"
echo "$REMOTE_JSON"

REMOTE_LEN="$(curl -sSI "${DOWNLOAD_URL}" | awk 'tolower($1)=="content-length:" {gsub("\r",""); print $2}' | tail -n1)"
if [[ "$REMOTE_LEN" != "$SIZE_BYTES" ]]; then
  echo "Error: Remote APK Content-Length ($REMOTE_LEN) != local size ($SIZE_BYTES)" >&2
  exit 1
fi

# Cache this published release locally so future releases auto-generate incremental patches
CACHE_APK_NAME="adb-bridge-code${VERSION_CODE}-v${VERSION_NAME}.apk"
cp "$APK_PATH" "$HISTORY_DIR/$CACHE_APK_NAME"
python3 - "$HISTORY_DIR/code${VERSION_CODE}.meta.json" "$VERSION_CODE" "$VERSION_NAME" "$CACHE_APK_NAME" "$SHA256" <<'PY'
import glob, json, os, sys
meta_out, vc, vn, apk_file, sha = sys.argv[1:]
with open(meta_out, "w", encoding="utf-8") as f:
    json.dump({"versionCode": int(vc), "versionName": vn, "apkFile": apk_file, "sha256": sha}, f, indent=2)
# Prune older cached releases beyond latest 5
hist_dir = os.path.dirname(meta_out)
metas = []
for p in glob.glob(os.path.join(hist_dir, "*.meta.json")):
    try:
        m = json.load(open(p, encoding="utf-8"))
        metas.append((int(m["versionCode"]), p, os.path.join(hist_dir, m["apkFile"])))
    except Exception:
        pass
metas.sort(key=lambda x: x[0], reverse=True)
for _, mp, ap in metas[5:]:
    for fpath in (mp, ap):
        if os.path.exists(fpath):
            os.remove(fpath)
PY

echo "==> Publish complete and verified! (${DOWNLOAD_URL}, ${SIZE_BYTES} bytes)"
