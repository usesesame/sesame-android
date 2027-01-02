#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <unsigned apk> <unsigned aab>" >&2
  exit 2
fi

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
apk_in="$(readlink -f "$1")"
aab_in="$(readlink -f "$2")"
. "$script_dir/env.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
release="$work/release"
repo="$work/repo"
name=sesame-android-0.0.0
export test_folder="$work" real_apksigner="$ANDROID_HOME/build-tools/36.1.0/apksigner" real_jarsigner="$JAVA_HOME/bin/jarsigner"

make_key() {
  keytool -genkeypair -keystore "$work/$3.p12" -storetype PKCS12 -storepass "$2" \
    -alias "$1" -keyalg RSA -keysize 2048 -validity 400 -dname "CN=Fictional $1" > /dev/null 2>&1
  keytool -list -v -keystore "$work/$3.p12" -storepass "$2" -alias "$1" \
    | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f'
}

app_password="fictional-app-pass "
upload_password=fictional-upload-pass
app_cert="$(make_key app "$app_password" app)"
upload_cert="$(make_key upload "$upload_password" upload)"
other_password=fictional-other
make_key other "$other_password" other > /dev/null
make_key app "$app_password" two-keys > /dev/null
make_key second "$app_password" two-keys > /dev/null

mkdir -p "$work/bin" "$work/sdk/build-tools/36.1.0"
cat > "$work/sdk/build-tools/36.1.0/apksigner" <<'EOF'
#!/usr/bin/env bash
! (env; echo "$@") | grep -q 'fictional-[a-z]*-pass' || echo apksigner >> "$test_folder/leaks"
"$real_apksigner" "$@" || exit
if [ "$1" = sign ]; then . "$test_folder/after-apk"; fi
EOF
cat > "$work/bin/jarsigner" <<'EOF'
#!/usr/bin/env bash
! (env; echo "$@") | grep -q 'fictional-[a-z]*-pass' || echo jarsigner >> "$test_folder/leaks"
if [ "$1" = -verify ] && [ -n "${CHECK_CRASHES:-}" ]; then exit 134; fi
"$real_jarsigner" "$@" || exit
if [ "$1" != -verify ]; then . "$test_folder/after-bundle"; fi
EOF
for helper in cat cmp cp git keytool mkdir mktemp mv rm sed sha256sum tr; do
  cat > "$work/bin/$helper" <<EOF
#!/bin/bash
! (/usr/bin/env; echo "\$@") | /usr/bin/grep -q 'fictional-[a-z]*-pass' || echo $helper >> "\$test_folder/leaks"
exec $(command -v "$helper") "\$@"
EOF
done
cat > "$work/gh" <<'EOF'
#!/usr/bin/env bash
all_pages=
if [ "$2" = --paginate ]; then all_pages=1; set -- "$1" "${@:3}"; fi
case "$1 $2" in
  "api repos/usesesame/sesame-android/immutable-releases") echo "{\"enabled\":${IMMUTABLE:-true}}" | jq -r "$4" ;;
  "api repos/usesesame/sesame-android/commits/tags/v0.0.0")
    [ -z "${TAG_MOVES:-}" ] || [ ! -e "$test_folder/draft/sesame-android-0.0.0.apk" ] || TAGGED=moved
    echo "{\"sha\":\"$TAGGED\"}" | jq -r "$4" ;;
  "api repos/usesesame/sesame-android/releases?per_page=100")
    echo '[{"id": 1, "tag_name": "v0.0.1", "draft": false}]' | jq -r "$4"
    [ -z "$all_pages" ] || echo "${RELEASES:-[{\"id\": 7, \"tag_name\": \"v0.0.0\", \"draft\": true\}]}" | jq -r "$4" ;;
  "api repos/usesesame/sesame-android/releases/7")
    for file in "$test_folder"/draft/*; do
      jq -n --arg name "$(basename "$file")" --arg digest "sha256:$(sha256sum "$file" | cut -d' ' -f1)" '{$name, $digest}'
    done | jq -s --arg tag "${RENAMED:-v0.0.0}" '{draft: true, tag_name: $tag, assets: .}' | jq -r "$4" ;;
  "release upload")
    shift 6
    [ -z "${BROKEN_UPLOAD:-}" ] || set -- "$1"
    [ -z "${APK_CHANGES:-}" ] || echo changed >> "$1"
    cp "$@" "$test_folder/draft" ;;
  "api --method") [ "$3 $4 $6" = "PATCH repos/usesesame/sesame-android/releases/7 draft=false" ] && echo published >> "$test_folder/done" ;;
  "release verify-asset") cmp -s "$4" "$test_folder/draft/$4" && echo verified >> "$test_folder/done" ;;
  *) exit 64 ;;
esac
EOF
cat > "$work/sort" <<'EOF'
#!/usr/bin/env bash
[ "${LC_ALL:-}" = C ] || set -- -f "$@"
exec /usr/bin/sort "$@"
EOF
chmod +x "$work"/bin/* "$work/gh" "$work/sort" "$work/sdk/build-tools/36.1.0/apksigner"

mkdir -p "$repo/scripts"
cp "$script_dir/env.sh" "$script_dir/sign-release.sh" "$script_dir/publish-release.sh" "$repo/scripts"
sed -i "s/^readonly app_cert=8676acc320a57384d6a687046defcc86366b752399ca13e717e00ed0c399ee5d$/readonly app_cert=$app_cert/
  s/^readonly upload_cert=cae2256bc41cbc327ff7a31191103fd8d1485f6f5a60467320b8e3774edd9766$/readonly upload_cert=$upload_cert/" "$repo/scripts/sign-release.sh"
echo "export PATH=\"$work/bin:\$PATH\" ANDROID_HOME=\"$work/sdk\"" >> "$repo/scripts/env.sh"
save() {
  git -C "$repo" add -A
  git -C "$repo" -c user.name=Fictional -c user.email=fictional@example.test commit -q --allow-empty -m "$1"
}
git init -q -b main "$repo"
save first
git clone -q --bare "$repo" "$work/origin.git"
git -C "$repo" remote add origin "$work/origin.git"
commit="$(git -C "$repo" rev-parse HEAD)"

digest() { sha256sum "$1" | cut -d' ' -f1; }

fresh() {
  rm -rf "$release" "$work/artifact" "$work/leaks" "$work/draft" "$work/done"
  git -C "$repo" reset -q --hard "$commit"
  git -C "$repo" clean -qfd
  mkdir -p "$release/build" "$work/artifact"
  cp "$apk_in" "$release/build/$name-unsigned.apk"
  cp "$aab_in" "$release/build/$name-unsigned.aab"
  cp "$release"/build/* "$work/artifact"
  echo '{"fictional":"libraries"}' > "$work/artifact/$name.cdx.json"
  echo "a false checksum file" > "$work/artifact/SHA256SUMS.unsigned"
  echo "a file nobody asked for" > "$work/artifact/$name.apk"
  draft_files
  echo '{"fictional":"signature"}' > "$release/github/SHA256SUMS.unsigned.sigstore.json"
  app_keys=app upload_keys=upload first="$app_password" second="$upload_password" after_apk="" after_bundle=""
}

draft_files() {
  "$script_dir/draft-files.sh" "$work/artifact" 0.0.0 "$commit" "$(digest "$release/build/$name-unsigned.apk")" \
    "$(digest "$release/build/$name-unsigned.aab")" "$(digest "$work/artifact/$name.cdx.json")" "$release/github" > "$work/out.txt" 2>&1
}

when_asked() {
  local waited=0
  until grep -q "$1" "$work/out.txt" || [ -e "$work/ended" ] || [ "$((waited += 1))" -gt 600 ]; do sleep 0.1; done
  printf '%s' "$2"
}

sign() {
  local command
  rm -f "$work/ended"
  : > "$work/out.txt"
  echo "$after_apk" > "$work/after-apk"
  echo "$after_bundle" > "$work/after-bundle"
  command="$(printf '%q ' env APP_KEYSTORE="$work/$app_keys.p12" UPLOAD_KEYSTORE="$work/$upload_keys.p12" "$@" \
    "$repo/scripts/sign-release.sh" "$release" 0.0.0)"
  { when_asked "app key: " "$first"$'\n'; when_asked "upload key: " "$second"$'\n'; when_asked never ""; } \
    | { got=0; script -qefc "$command" /dev/null > "$work/out.txt" || got=$?; touch "$work/ended"; exit "$got"; }
}

failures=0
fail() {
  echo "FAIL $1"
  sed 's/^/  /' "$work/out.txt"
  failures=$((failures + 1))
}

signs() {
  local label="$1"
  shift
  if ! sign "$@"; then
    fail "$label"
  elif [ "$(cd "$release/signed" && echo *)" != "SHA256SUMS $name.aab $name.apk" ] \
    || [ "$(cat "$release/signed/SHA256SUMS")" != "# commit $commit"$'\n'"$(digest "$release/signed/$name.apk")  $name.apk" ] \
    || ! cmp -s <(unzip -p "$release/signed/$name.aab" -x 'META-INF/*' | sha256sum) <(unzip -p "$aab_in" -x 'META-INF/*' | sha256sum); then
    fail "$label: the finished files are not the expected ones"
  else
    tidy "$label"
  fi
}

refuses() {
  local label="$1" reason="$2"
  shift 2
  if sign "$@"; then
    fail "$label: it was signed"
  elif ! grep -q "$reason" "$work/out.txt"; then
    fail "$label: another reason was given"
  elif [ -e "$release/signed" ]; then
    fail "$label: something was left that looks finished"
  else
    tidy "$label"
  fi
}

tidy() {
  if compgen -G "$release/signing.*" > /dev/null; then
    fail "$1: the private folder was left behind"
  elif grep -q 'fictional-[a-z]*-pass' "$work/out.txt"; then
    fail "$1: a password was shown"
  elif [ -e "$work/leaks" ]; then
    fail "$1: a password reached $(sort -u "$work/leaks" | paste -sd ' ')"
  else
    echo "ok $1"
  fi
}

fresh
signs "the build GitHub made is signed with both keys"
before="$(cat "$release"/signed/* | sha256sum)"
if sign || [ "$(cat "$release"/signed/* | sha256sum)" != "$before" ]; then
  fail "a second try changed a finished release"
else
  echo "ok a second try changes nothing"
fi

fresh
after_apk="echo changed > '$release/build/$name-unsigned.aab'"
signs "a file changed during signing is not used"
fresh
signs "a trace and a shared variable give no password away" password=shared bash -xa

compared="is not the one GitHub made"
fresh
echo changed >> "$release/build/$name-unsigned.apk"
refuses "an APK GitHub did not build" "$compared"
fresh
echo changed >> "$release/build/$name-unsigned.aab"
refuses "a bundle GitHub did not build" "$compared"
fresh
echo changed >> "$release/github/$name.cdx.json"
refuses "another list of libraries" "$compared"
fresh
(cd "$release/build" && sha256sum "$name-unsigned.apk" "$name-unsigned.aab" > "$release/github/SHA256SUMS.unsigned")
refuses "checksums that do not come from GitHub" "$compared"
fresh
echo "$(digest "$apk_in")  another.apk" >> "$release/github/SHA256SUMS.unsigned"
refuses "a checksum file with one more name" "$compared"
fresh
rm "$release/github/SHA256SUMS.unsigned"
refuses "no checksums from GitHub" "No such file"
fresh
echo changed >> "$repo/scripts/publish-release.sh"
refuses "a checkout with changes" "has changes"
fresh
save "not on main"
refuses "a commit that is not on main" "is not on main"

fresh
app_keys=other upload_keys=app first="$other_password" second="$app_password"
refuses "another app key" "app key alone"
fresh
upload_keys=other second="$other_password"
refuses "another upload key" "upload key alone"
fresh
upload_keys=none
refuses "a missing keystore" "none.p12"
fresh
app_keys=two-keys
refuses "a keystore with two keys" "exactly one key"
fresh
first=fictional-wrong
refuses "a wrong password for the app key" "does not open with that password"
fresh
second=fictional-wrong
refuses "a wrong password for the upload key" "does not open with that password"

fresh
after_apk="/bin/cp '$release'/signing.*/signed/$name.apk '$work/once.apk'
  APP='$app_password' OTHER='$other_password' \"\$real_apksigner\" sign --ks '$work/app.p12' --ks-pass env:APP \
    --next-signer --ks '$work/other.p12' --ks-pass env:OTHER --v3-signing-enabled false --v4-signing-enabled false \
    --out '$release'/signing.*/signed/$name.apk '$work/once.apk'"
refuses "an APK with a second signer" "app key alone"
bundle="\$(echo '$release'/signing.*/signed/$name.aab)"
fresh
after_bundle="\"\$real_jarsigner\" -keystore '$work/other.p12' -storepass '$other_password' \
    -signedjar $bundle '$release/build/$name-unsigned.aab' other > /dev/null
  \"\$real_jarsigner\" -keystore '$work/upload.p12' -storepass '$upload_password' $bundle upload > /dev/null"
refuses "a bundle with a second signer" "upload key alone"
fresh
after_bundle="echo added > '$work/added.txt' && (cd '$work' && zip -q $bundle added.txt)"
refuses "a bundle with a file added after signing" "cover exactly its files"
refuses "the same bundle when Java speaks German" "cover exactly its files" _JAVA_OPTIONS=-Duser.language=de
fresh
after_bundle="(cd '$work' && unzip -qo $bundle BundleConfig.pb && echo changed >> BundleConfig.pb && zip -q $bundle BundleConfig.pb)"
refuses "a bundle with a file changed after signing" "cover exactly its files"
fresh
refuses "a bundle whose check crashed" "cover exactly its files" CHECK_CRASHES=1

fresh
first=$'\003'
refuses "Ctrl+C at the first password" "app key: "
fresh
second=$'\003'
refuses "Ctrl+C after the APK was signed" "upload key: "
fresh
after_apk="kill -TERM \$PPID"
refuses "a stop in the middle of signing" "app key: "

if [ "$(echo "$work"/release/github/*)" != "$(printf '%s ' "$release"/github/{SHA256SUMS.unsigned,SHA256SUMS.unsigned.sigstore.json,$name.cdx.json} | sed 's/ $//')" ] \
  || [ "$(head -1 "$release/github/SHA256SUMS.unsigned")" != "# commit $commit" ] \
  || [ "$(wc -l < "$release/github/SHA256SUMS.unsigned")" -ne 4 ]; then
  fail "the draft takes more than its own files from the build"
else
  echo "ok the draft takes only its own files from the build"
fi
for file in "$name-unsigned.apk" "$name-unsigned.aab" "$name.cdx.json"; do
  fresh
  rm -r "$release/github"
  cp "$work/artifact/$name.cdx.json" "$work/libraries"
  echo changed >> "$work/artifact/$file"
  if "$script_dir/draft-files.sh" "$work/artifact" 0.0.0 "$commit" "$(digest "$apk_in")" "$(digest "$aab_in")" \
    "$(digest "$work/libraries")" "$release/github" > "$work/out.txt" 2>&1; then
    fail "the draft accepts a changed $file"
  else
    echo "ok the draft refuses a changed $file"
  fi
done

fresh
sign || fail "a release to publish"
cp -r "$release" "$work/signed-release"
publish() {
  env PATH="$work/gh-bin:$PATH" TAGGED="$commit" "$@" "$repo/scripts/publish-release.sh" "$release" 0.0.0 > "$work/out.txt" 2>&1
}
mkdir "$work/gh-bin"
mv "$work/gh" "$work/sort" "$work/gh-bin"
ready() {
  rm -rf "$release" "$work/draft" "$work/done"
  cp -r "$work/signed-release" "$release"
  cp -r "$release/github" "$work/draft"
}
stays_a_draft() {
  local label="$1"
  shift
  if publish "$@" || [ -e "$work/done" ]; then
    fail "$label: it was published"
  else
    echo "ok $label stops the release"
  fi
}

ready
if publish LC_ALL=en_US.UTF-8 && [ "$(cat "$work/done")" = $'published\nverified' ]; then
  echo "ok a complete draft is published and then verified"
else
  fail "a complete draft was not published and verified"
fi
ready
stays_a_draft "a release that could still be changed later" IMMUTABLE=false
ready
stays_a_draft "a moved tag" TAGGED=0000000000000000000000000000000000000000
ready
stays_a_draft "a tag that moves during the upload" TAG_MOVES=1
ready
stays_a_draft "a draft that is renamed during the upload" RENAMED=v0.0.1
ready
stays_a_draft "an APK that changes during the upload" APK_CHANGES=1
stays_untouched() {
  ready
  stays_a_draft "$1" RELEASES="$2"
  [ ! -e "$work/draft/$name.apk" ] || fail "$1: something was uploaded"
}
stays_untouched "a tag without a release" '[]'
stays_untouched "a release that is already published" '[{"id": 7, "tag_name": "v0.0.0", "draft": false}]'
stays_untouched "a second draft for the tag" \
  '[{"id": 7, "tag_name": "v0.0.0", "draft": true}, {"id": 8, "tag_name": "v0.0.0", "draft": true}]'
ready
stays_a_draft "an upload that broke off" BROKEN_UPLOAD=1
ready
echo extra > "$work/draft/another.apk"
stays_a_draft "an extra file in the draft"
ready
echo changed >> "$work/draft/$name.cdx.json"
stays_a_draft "a changed file in the draft"
ready
rm "$work/draft/SHA256SUMS.unsigned.sigstore.json"
stays_a_draft "a missing signature of GitHub"
ready
echo changed >> "$release/signed/$name.apk"
stays_a_draft "an APK that changed after signing"

if [ "$failures" -ne 0 ]; then
  echo "$failures release checks failed"
  exit 1
fi
echo "all release checks passed"
