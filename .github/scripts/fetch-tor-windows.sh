#!/usr/bin/env bash
# Downloads Tor for the Windows build (sync from anywhere) from the Tor
# Project and checks its signature before anything uses it.
#
#   .github/scripts/fetch-tor-windows.sh <output dir>
#
# Source: the Tor Expert Bundle, the Tor Project's package for apps that
# ship tor (https://www.torproject.org/download/tor/). The archive must be
# signed by the Tor Browser Developers key, pinned by fingerprint below.
# The SHA-256 of the archive is printed so it can be compared with
# sha256sums-signed-build.txt in the same release folder.
set -euo pipefail

VERSION="${TOR_BUNDLE_VERSION:-15.0.22}"
KEY_FPR="EF6E286DDA85EA2A4BA7DE684E2C6E8793298290" # Tor Browser Developers (signing key)
out="${1:?output dir}"
work="$(mktemp -d)"
name="tor-expert-bundle-windows-x86_64-$VERSION.tar.gz"
base="https://archive.torproject.org/tor-package-archive/torbrowser/$VERSION"

curl -fsSL --retry 3 -o "$work/$name" "$base/$name"
curl -fsSL --retry 3 -o "$work/$name.asc" "$base/$name.asc"

export GNUPGHOME="$work/gnupg"
mkdir -m 700 "$GNUPGHOME"
if ! gpg --batch --auto-key-locate nodefault,wkd --locate-keys torbrowser@torproject.org; then
  curl -fsSL --retry 3 "https://keys.openpgp.org/vks/v1/by-fingerprint/$KEY_FPR" | gpg --batch --import
fi
# The signature must be good AND made by the pinned key (VALIDSIG ends with
# the primary key fingerprint), whatever else the keyring holds.
gpg --batch --status-fd 1 --verify "$work/$name.asc" "$work/$name" > "$work/status" 2>/dev/null || true
if ! grep -Eq "^\[GNUPG:\] VALIDSIG .* $KEY_FPR\$" "$work/status"; then
  cat "$work/status"
  echo "::error::Tor Expert Bundle $VERSION: signature check failed. Nothing was used."
  exit 1
fi
echo "Signature OK (Tor Browser Developers). SHA-256: $(sha256sum "$work/$name" | cut -d' ' -f1)  $name"

mkdir -p "$work/x" "$out"
tar -xzf "$work/$name" -C "$work/x"
cp "$work/x/tor/tor.exe" "$out/"
# Any DLLs tor.exe needs travel with it (recent bundles have none).
find "$work/x/tor" -maxdepth 1 -name '*.dll' -exec cp {} "$out/" \;
echo "$VERSION" > "$out/VERSION.txt"
ls -l "$out"
