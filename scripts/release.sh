#!/usr/bin/env bash
# Cut an Aster-Android release to all four channels.
#
#   bash scripts/release.sh 0.6.156            full release
#   bash scripts/release.sh 0.6.156 --dry-run  build and sign, publish nothing
#
# Builds from a clean clone of origin/main so no in-progress work is ever packaged.
# The full flavor builds on this machine; the fdroid flavor builds from the tag inside
# the F-Droid buildserver container (scripts/build_fdroid_in_container.sh), so the bytes
# match what F-Droid rebuilds. Docker Desktop must be running.
# Signing happens locally and never in CI: the keystore stays off the public repo.
#
# F-Droid contract: the fdroiddata recipe pins AllowedAPKSigningKeys to our certificate
# and fetches Aster-Mail-fdroid-<version>.apk from the tag through Binaries:. F-Droid
# rebuilds the fdroid flavor from the tagged source, copies our signature onto their
# build, and publishes our APK only if the two match byte for byte. Every tag must
# therefore carry that asset, signed with the release key, and the fdroid APK must never
# be zipaligned after the build.
#
# Release notes: write them to $work/notes-<version>.md before running.
# Play changelog: fastlane/metadata/android/en-US/changelogs/<versionCode>.txt must
# already be committed on main.
set -euo pipefail

ver="${1:-}"
if [ -z "$ver" ]; then
  echo "usage: bash scripts/release.sh <version> [--dry-run]" >&2
  exit 2
fi
shift
dry_run=0
for a in "$@"; do
  if [ "$a" = "--dry-run" ]; then dry_run=1; fi
done
skip_fdroid="${ASTER_SKIP_FDROID:-0}"
branch="${ASTER_RELEASE_BRANCH:-main}"

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="${ASTER_RELEASE_WORKDIR:-$repo_root/../.release_work}"
clone="$work/Aster-Android-$ver"
out_dir="$work/out-$ver"
notes="$work/notes-$ver.md"
cert_sha="88b0a8a6fb94ee73a454a0f92732bd408e92e51ec1e9556744e5f00556100977"
play_cert_sha="c20da21dda9d35452675341911b001e53280b5c891ab909b13bf27637740a6af"

say() { echo; echo "== $* =="; }
die() { echo "FAIL: $*" >&2; exit 1; }
colon_fp() { echo "$1" | tr 'a-f' 'A-F' | sed 's/../&:/g; s/:$//'; }
cert_colon="$(colon_fp "$cert_sha")"
play_colon="$(colon_fp "$play_cert_sha")"
has_fp() { grep -qF "$1" < <(tr 'a-f' 'A-F' < "$2"); }

say "preflight"
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-${LOCALAPPDATA:-}/Android/Sdk}}"
apksigner=""
bt_ver=""
for bt in 35.0.0 34.0.0; do
  for cand in "$sdk/build-tools/$bt/apksigner.bat" "$sdk/build-tools/$bt/apksigner"; do
    if [ -f "$cand" ] && [ -z "$apksigner" ]; then
      apksigner="$cand"
      bt_ver="$bt"
    fi
  done
done
[ -n "$apksigner" ] || die "apksigner not found under $sdk/build-tools"
command -v gh >/dev/null || die "gh CLI not found"
if [ "$skip_fdroid" != "1" ]; then
  command -v docker >/dev/null || die "docker not found, the fdroid flavor builds inside the F-Droid buildserver image"
  docker info >/dev/null 2>&1 || die "docker is not running"
fi
gh auth status >/dev/null 2>&1 || die "gh is not authenticated"
[ -f "$repo_root/app/google-services.json" ] || die "app/google-services.json missing (gitignored build input)"
[ -f "$repo_root/keystore/aster-mail-upload-v3.jks" ] || die "signing keystore missing"
[ -f "$notes" ] || die "no release notes at $notes"
grep -q '[^[:space:]]' "$notes" || die "release notes at $notes are empty"
echo "apksigner: $apksigner (build-tools $bt_ver)"
echo "notes:     $notes"

if git ls-remote --tags https://github.com/Aster-Privacy/Aster-Android.git "refs/tags/v$ver" | grep -q .; then
  die "tag v$ver already exists on the remote"
fi

say "clean clone"
rm -rf "$clone"
mkdir -p "$work"
git clone -q --branch "$branch" https://github.com/Aster-Privacy/Aster-Android.git "$clone"
cd "$clone"
echo "HEAD $(git rev-parse --short HEAD)"

verification="$clone/scripts/apk_verification.md"
[ -f "$verification" ] || die "scripts/apk_verification.md missing on main"
has_fp "$cert_colon" "$verification" || die "scripts/apk_verification.md does not carry the release fingerprint $cert_colon"
has_fp "$play_colon" "$verification" || die "scripts/apk_verification.md does not carry the Play fingerprint $play_colon"
for fp in $(grep -oiE '([0-9a-f]{2}:){31}[0-9a-f]{2}' "$verification" | tr 'a-f' 'A-F'); do
  [ "$fp" = "$cert_colon" ] || [ "$fp" = "$play_colon" ] || die "scripts/apk_verification.md carries an unknown fingerprint $fp"
done

cur_vc=$(grep -oE 'versionCode = [0-9]+' app/build.gradle.kts | grep -oE '[0-9]+' | head -1)
[ -n "$cur_vc" ] || die "could not read versionCode from main"
for tag in $(git tag -l 'v*' --sort=-v:refname | head -20); do
  tag_vc=$(git show "$tag:app/build.gradle.kts" 2>/dev/null | grep -oE 'versionCode = [0-9]+' | grep -oE '[0-9]+' | head -1)
  if [ -n "$tag_vc" ] && [ "$tag_vc" -gt "$cur_vc" ]; then
    cur_vc="$tag_vc"
  fi
done
vc="${ASTER_VERSION_CODE:-$((cur_vc + 1))}"
[ "$vc" -gt "$cur_vc" ] || die "versionCode $vc is not higher than the highest released $cur_vc"
echo "version:   $ver (versionCode $vc, highest released $cur_vc)"

head_sha="$(git rev-parse HEAD)"
if [ "${ASTER_SKIP_CI_CHECK:-0}" != "1" ]; then
  ci=$(gh api "repos/Aster-Privacy/Aster-Android/commits/$head_sha/check-runs"     -q '[.check_runs[] | select(.name != "verify") | "\(.conclusion // "pending") \(.name)"] | .[]' 2>/dev/null || true)
  if echo "$ci" | grep -qE '^(failure|timed_out|cancelled) '; then
    echo "$ci" | grep -E '^(failure|timed_out|cancelled) ' >&2
    die "CI is not green on $head_sha, fix main first or set ASTER_SKIP_CI_CHECK=1"
  fi
  echo "CI on $head_sha: ${ci:-no checks reported}"
fi

cp "$repo_root/app/google-services.json" app/google-services.json
if [ -f "$repo_root/local.properties" ]; then
  cp "$repo_root/local.properties" local.properties
else
  printf 'sdk.dir=%s\n' "$(printf '%s' "$sdk" | tr '\\\\' '/' | sed 's|/|\\\\|g; s|^\([A-Za-z]\):|\1\\:|')" > local.properties
fi
mkdir -p keystore
cp "$repo_root/keystore/aster-mail-upload-v3.jks" keystore/
cp "$repo_root/keystore/.upload_v3_password" keystore/
pw_file="$clone/keystore/.upload_v3_password"
KEYSTORE_PASSWORD="$(tr -d '\r\n' < "$pw_file")"
KEY_PASSWORD="$KEYSTORE_PASSWORD"
export KEYSTORE_PASSWORD KEY_PASSWORD

say "version bump"
python - "$ver" "$vc" <<'PY'
import io, re, sys
ver, vc = sys.argv[1], sys.argv[2]
p = "app/build.gradle.kts"
s = io.open(p, encoding="utf-8").read()
s = re.sub(r"versionCode = \d+", "versionCode = " + vc, s, count=1)
s = re.sub(r'versionName = "[^"]+"', 'versionName = "' + ver + '"', s, count=1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
PY

changelog="fastlane/metadata/android/en-US/changelogs/$vc.txt"
[ -f "$changelog" ] || die "missing Play changelog $changelog, commit it on main first"
size=$(wc -c < "$changelog")
[ "$size" -le 500 ] || die "Play changelog is ${size}B, cap is 500B"
echo "Play changelog $changelog is ${size}B"

git add app/build.gradle.kts
git commit -q -m "chore(release): $ver"
git tag -a "v$ver" -m "v$ver"
echo "committed and tagged v$ver"

# Separate gradle invocations on purpose. is_fdroid_build is true when ANY task
# name contains "fdroid", so building both flavors in one call would silently
# strip signing from the full flavor.
say "build full flavor (signed)"
./gradlew --no-daemon assembleFullRelease bundleFullRelease

# The fdroid flavor is built on Linux inside the F-Droid buildserver image, from the
# tag, the way F-Droid builds it, so the published APK matches their rebuild.
if [ "$skip_fdroid" = "1" ]; then
  say "fdroid flavor skipped (ASTER_SKIP_FDROID=1)"
else
  say "build fdroid flavor (unsigned, F-Droid buildserver container)"
  bash scripts/build_fdroid_in_container.sh "v$ver" "$work/fdroid-$ver"
fi

full_apk="app/build/outputs/apk/full/release/app-full-release.apk"
fdroid_unsigned="$work/fdroid-$ver/app-fdroid-release-unsigned.apk"
aab="app/build/outputs/bundle/fullRelease/app-full-release.aab"
[ -f "$full_apk" ] || die "full APK not produced at $full_apk"
[ "$skip_fdroid" = "1" ] || [ -f "$fdroid_unsigned" ] || die "fdroid APK not produced at $fdroid_unsigned"
[ -f "$aab" ] || die "AAB not produced at $aab"
mapping_archive="$work/mappings/$ver"
mkdir -p "$mapping_archive"
for m in app/build/outputs/mapping/fullRelease/mapping.prt app/build/outputs/mapping/fullRelease/mapping.txt; do
  [ -f "$m" ] && cp "$m" "$mapping_archive/"
done
ls "$mapping_archive"/mapping.* >/dev/null 2>&1 || die "R8 mapping not produced under app/build/outputs/mapping/fullRelease"
echo "mapping archived to $mapping_archive"

rm -rf "$out_dir"
mkdir -p "$out_dir"
if [ "$skip_fdroid" != "1" ]; then
say "sign fdroid APK"
# Never zipalign the fdroid APK. Build-tools 35 and newer re-align during signing by
# default, which rewrites zip padding into 0xd935 extra fields that F-Droid's rebuild
# does not have, so the signature no longer covers identical bytes and verification
# fails. Build-tools 34 never re-aligned and has no flag for it.
align_flag=""
if [ "$bt_ver" != "34.0.0" ]; then align_flag="--alignment-preserved"; fi
"$apksigner" sign --ks keystore/aster-mail-upload-v3.jks --ks-key-alias aster-mail \
  --ks-pass env:KEYSTORE_PASSWORD --key-pass env:KEYSTORE_PASSWORD \
  $align_flag --out "$out_dir/Aster-Mail-fdroid-$ver.apk" "$fdroid_unsigned"
fi

# Asset names say which build they are. Aster-Mail.apk is the fixed name the website
# resolves, the -full copy pins this version, and Aster-Mail-fdroid-<ver>.apk is the
# exact name the F-Droid recipe fetches.
cp "$full_apk" "$out_dir/Aster-Mail.apk"
cp "$full_apk" "$out_dir/Aster-Mail-$ver-full.apk"
cp "$aab" "$out_dir/Aster-Mail-$ver-full.aab"
apks=("Aster-Mail.apk" "Aster-Mail-$ver-full.apk")
if [ "$skip_fdroid" != "1" ]; then apks+=("Aster-Mail-fdroid-$ver.apk"); fi
for apk in "${apks[@]}"; do
  (cd "$out_dir" && sha256sum --text "$apk" > "$apk.sha256") || die "could not write $apk.sha256"
done

say "verify signatures"
signed=("$out_dir/Aster-Mail.apk")
if [ "$skip_fdroid" != "1" ]; then signed+=("$out_dir/Aster-Mail-fdroid-$ver.apk"); fi
for f in "${signed[@]}"; do
  got=$("$apksigner" verify --print-certs "$f" | grep -i "SHA-256 digest" | head -1 | grep -oE '[0-9a-f]{64}')
  [ "$got" = "$cert_sha" ] || die "$(basename "$f") signer is $got, expected $cert_sha"
  echo "  OK $(basename "$f") signed by $cert_sha"
done

if [ "$skip_fdroid" != "1" ]; then
bad=$(python - "$out_dir/Aster-Mail-fdroid-$ver.apk" <<'PY'
import struct, sys, zipfile
data = open(sys.argv[1], "rb").read()
n = 0
for zi in zipfile.ZipFile(sys.argv[1]).infolist():
    if zi.filename.startswith("META-INF/"):
        continue
    off = zi.header_offset
    nm_len, ex_len = struct.unpack_from("<HH", data, off + 26)
    ex = data[off + 30 + nm_len: off + 30 + nm_len + ex_len]
    i = 0
    while i + 4 <= len(ex):
        hid, sz = struct.unpack_from("<HH", ex, i)
        if hid == 0xd935:
            n += 1
            break
        i += 4 + sz
print(n)
PY
)
[ "$bad" = "0" ] || die "$bad entries carry 0xd935 padding, --alignment-preserved was missed"
echo "  OK alignment preserved ($bad padded entries)"

leak=$(unzip -p "$out_dir/Aster-Mail-fdroid-$ver.apk" 'classes*.dex' 2>/dev/null \
  | grep -acE "com/google/android/gms|com/google/firebase|com/google/android/play" || true)
[ "${leak:-0}" = "0" ] || die "fdroid APK references proprietary Google classes ($leak hits)"
echo "  OK fdroid APK carries no Google Play Services, Firebase, or Play classes"

# Text assets are packed raw, so a CRLF checkout of an html or js file changes the
# APK bytes and F-Droid's Linux rebuild no longer matches. .gitattributes forces LF,
# this catches a checkout that ignored it. META-INF/services must be LF too, because
# that is what R8 emits on Linux and therefore what F-Droid's rebuild contains.
# Python reads the entries in binary mode, because unzip -p on Windows rewrites
# newlines on the way out.
crlf=$(python - "$out_dir/Aster-Mail-fdroid-$ver.apk" <<'PYEOL'
import re, sys, zipfile
z = zipfile.ZipFile(sys.argv[1])
hits = [n for n in z.namelist() if (re.search(r"\.(html|js|css|json|txt)$", n) or n.startswith("META-INF/services/")) and b"\r" in z.read(n)]
for n in hits:
    print("CRLF:", n, file=sys.stderr)
print(len(hits))
PYEOL
)
[ "$crlf" = "0" ] || die "$crlf text assets in the fdroid APK carry CRLF line endings"
echo "  OK fdroid APK text assets use LF line endings"
fi

say "release notes"
final_notes="$out_dir/notes-$ver.md"
if has_fp "$cert_colon" "$notes"; then
  cp "$notes" "$final_notes"
else
  { cat "$notes"; printf '\n\n'; cat "$verification"; } > "$final_notes"
fi
has_fp "$cert_colon" "$final_notes" || die "release notes do not carry the release fingerprint"
for fp in $(grep -oiE '([0-9a-f]{2}:){31}[0-9a-f]{2}' "$final_notes" | tr 'a-f' 'A-F'); do
  [ "$fp" = "$cert_colon" ] || [ "$fp" = "$play_colon" ] || die "release notes carry an unknown fingerprint $fp"
done
echo "  OK $final_notes carries the signing fingerprint"

if [ "$dry_run" = 1 ]; then
  say "dry run complete"
  echo "artifacts in $out_dir"
  echo "nothing pushed, nothing published"
  exit 0
fi

say "release pull request"
rel_branch="release/$ver"
rel_sha="$(git rev-parse HEAD)"
git push origin "HEAD:refs/heads/$rel_branch"
pr_url=$(gh pr create --repo Aster-Privacy/Aster-Android --base "$branch" --head "$rel_branch" \
  --title "chore(release): $ver" --body "Sets the version to $ver (versionCode $vc).")
pr="${pr_url##*/}"
echo "opened $pr_url"
for _ in $(seq 1 180); do
  reported=$(gh pr checks "$pr" --repo Aster-Privacy/Aster-Android --json name --jq '.[].name' 2>/dev/null || true)
  grep -qx build <<<"$reported" && grep -qx unit_tests <<<"$reported" && break
  sleep 30
done
gh pr checks "$pr" --repo Aster-Privacy/Aster-Android --required --watch --fail-fast --interval 30 \
  || die "required checks did not pass on $pr_url, nothing was tagged or published"
pr_check="${ASTER_PR_CHECK:-$repo_root/../Claude/scripts/public_pr_check.sh}"
if [ -f "$pr_check" ]; then
  (cd "$(dirname "$pr_check")/../.." && bash "$pr_check" Aster-Privacy/Aster-Android "$pr") \
    || die "pre-merge check failed on $pr_url, nothing was tagged or published"
fi
gh pr merge "$pr" --repo Aster-Privacy/Aster-Android --merge --match-head-commit "$rel_sha"
git fetch -q origin "$branch"
git merge-base --is-ancestor "$rel_sha" "origin/$branch" \
  || die "release commit $rel_sha is not on $branch after the merge"
echo "merged $pr_url into $branch"

say "push tag"
git push origin "v$ver"
git push origin --delete "$rel_branch" 2>/dev/null || true

say "GitHub release"
# Aster-Mail-fdroid-<ver>.apk is what the F-Droid recipe's Binaries: line fetches. The
# recipe is on AutoUpdateMode: Version / UpdateCheckMode: Tags, so their bot adds a
# build entry for this tag on its own cycle and 404s if the asset is missing.
assets=()
for apk in "${apks[@]}"; do assets+=("$out_dir/$apk" "$out_dir/$apk.sha256"); done
gh release create "v$ver" --repo Aster-Privacy/Aster-Android --title "v$ver" \
  --notes-file "$final_notes" "${assets[@]}"

say "carry APK to the site download target"
mail_tag=$(gh api repos/Aster-Privacy/Aster-Mail/releases/latest -q .tag_name)
gh release upload "$mail_tag" --repo Aster-Privacy/Aster-Mail --clobber \
  "$out_dir/Aster-Mail.apk" "$out_dir/Aster-Mail.apk.sha256"
echo "uploaded Aster-Mail.apk to Aster-Mail $mail_tag"
mail_body="$out_dir/mail-body-$mail_tag.md"
gh release view "$mail_tag" --repo Aster-Privacy/Aster-Mail --json body --jq .body > "$mail_body"
if has_fp "$cert_colon" "$mail_body"; then
  echo "Aster-Mail $mail_tag notes already carry the signing fingerprint"
else
  { cat "$mail_body"; printf '\n\n'; cat "$verification"; } > "$mail_body.new"
  gh release edit "$mail_tag" --repo Aster-Privacy/Aster-Mail --notes-file "$mail_body.new"
  echo "added the signing fingerprint to the Aster-Mail $mail_tag notes"
fi

say "Google Play"
play_key="${ASTER_PLAY_SERVICE_ACCOUNT_JSON:-$repo_root/../.ops/play_service_account.json}"
if [ -f "$play_key" ] && command -v fastlane >/dev/null; then
  fastlane supply --aab "$out_dir/Aster-Mail-$ver-full.aab" --json_key "$play_key" \
    --package_name org.astermail.android --track production --release_status completed \
    --skip_upload_metadata --skip_upload_images --skip_upload_screenshots
  echo "uploaded to Play production"
else
  mkdir -p "$HOME/Downloads"
  cp "$out_dir/Aster-Mail-$ver-full.aab" "$HOME/Downloads/"
  echo "NOT automated: no Play service account at $play_key, or fastlane is not installed."
  echo "AAB copied to ~/Downloads for manual upload."
  echo "To automate, see scripts/README_release.md."
fi

if [ -n "${ASTER_CHANNEL_AUDIT:-}" ]; then
  say "channel audit"
  bash "$ASTER_CHANNEL_AUDIT" "$ver" || true
fi
echo
echo "Release $ver published."
if [ "$skip_fdroid" = "1" ]; then
  echo "F-Droid skipped: no Aster-Mail-fdroid-$ver.apk on the tag, so F-Droid cannot publish this version."
else
  echo "F-Droid picks the tag up on its own build cycle and verifies Aster-Mail-fdroid-$ver.apk against their rebuild."
fi
