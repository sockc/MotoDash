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
gh secret set MOTODASH_KEYSTORE_PASSWORD --repo "$repo" < "$pass"
gh secret set MOTODASH_CERT_SHA256 --repo "$repo" < "$dir/signer.sha256"
echo "签名已配置。请在 GitHub Actions 运行 Android build。"
