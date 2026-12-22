#!/usr/bin/env bash
# Run on your own trusted computer; do not run on a public CI runner.
set -euo pipefail
umask 077
repo=sockc/MotoDash
dir="${HOME}/.motodash-signing"
mkdir -p "$dir"
chmod 700 "$dir"
key="$dir/motodash.p12"
pass="$dir/motodash.password"
command -v keytool >/dev/null
command -v openssl >/dev/null
command -v gh >/dev/null
gh auth status
if [[ -e "$key" || -e "$pass" ]]; then
  [[ -f "$key" && -f "$pass" ]] || { echo "签名备份不完整，停止，禁止生成新密钥"; exit 1; }
else
  # Never silently replace an existing remote signing identity.
  remote_names=$(gh secret list --repo "$repo" --json name --jq '.[].name')
  if grep -q '^MOTODASH_\(KEYSTORE_B64\|KEYSTORE_PASSWORD\|CERT_SHA256\)$' <<< "$remote_names"; then
    echo "仓库已有签名配置。请恢复原始本地签名备份，禁止生成新密钥。"; exit 1
  fi
  openssl rand -hex 32 > "$pass"
  export SIGN_PASS="$(cat "$pass")"
  keytool -genkeypair -storetype PKCS12 -keystore "$key" -storepass:env SIGN_PASS -keypass:env SIGN_PASS -alias motodash -keyalg RSA -keysize 3072 -validity 10950 -dname "CN=MotoDash, O=sockc"
  unset SIGN_PASS
fi
export SIGN_PASS="$(cat "$pass")"
fingerprint=$(LC_ALL=C keytool -list -v -keystore "$key" -storepass:env SIGN_PASS -alias motodash | LC_ALL=C grep -m1 'SHA256:' | sed 's/.*SHA256: *//;s/://g' | tr '[:upper:]' '[:lower:]')
[[ "$fingerprint" =~ ^[0-9a-f]{64}$ ]]
unset SIGN_PASS
if [[ -f "$dir/signer.sha256" ]]; then
  [[ "$(cat "$dir/signer.sha256")" == "$fingerprint" ]] || { echo "证书变化，停止"; exit 1; }
fi
printf '%s\n' "$fingerprint" > "$dir/signer.sha256"
echo "签名证书 SHA256: $fingerprint"
echo "务必离线备份 $dir 中的全部三个文件，后续不得重新生成。"
read -r -p "确认将此固定签名配置至 $repo (yes): " answer
[[ "$answer" == yes ]]
base64 < "$key" | tr -d '\n' | gh secret set MOTODASH_KEYSTORE_B64 --repo "$repo"
tr -d '\n' < "$pass" | gh secret set MOTODASH_KEYSTORE_PASSWORD --repo "$repo"
tr -d '\n' < "$dir/signer.sha256" | gh secret set MOTODASH_CERT_SHA256 --repo "$repo"
echo "签名已配置，开始构建固定签名 APK。"
gh workflow run android.yml --repo "$repo" --ref main
echo "查看：https://github.com/sockc/MotoDash/actions/workflows/android.yml"
