#!/usr/bin/env bash
# Downloads the two open models (about 3 GB) into models/, from Docker's public model catalogue.
# Both are Apache 2.0. The checksums are the ones the published results were measured with.
# Needs: curl, sha256sum (or shasum on macOS).
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p models

fetch() { # repository sha256 file
  local target="models/$3"
  if [ -f "$target" ]; then echo "$3 is already here"; return; fi
  echo "Downloading $3"
  local token
  token=$(curl -fsS "https://auth.docker.io/token?service=registry.docker.io&scope=repository:$1:pull" \
    | sed -E 's/.*"token" *: *"([^"]+)".*/\1/')
  curl -fL --retry 3 -H "Authorization: Bearer $token" -o "$target.part" \
    "https://registry-1.docker.io/v2/$1/blobs/sha256:$2"
  if command -v sha256sum >/dev/null; then echo "$2  $target.part" | sha256sum -c --quiet
  else echo "$2  $target.part" | shasum -a 256 -c --quiet; fi
  mv "$target.part" "$target"
}

fetch ai/qwen3-embedding 06507c7b42688469c4e7298b0a1e16deff06caf291cf0a5b278c308249c3e439 qwen3-embedding-0.6b-q8_0.gguf
fetch ai/qwen3 3605803b982cb64aead44f6c1b2ae36e3acdb41d8e46c8a94c6533bc4c67e597 qwen3-4b-instruct-2507-q4_K_M.gguf
