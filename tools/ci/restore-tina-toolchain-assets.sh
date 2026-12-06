#!/usr/bin/env bash
set -euo pipefail

REPO="${TINA_TOOLCHAIN_RELEASE_REPO:-${GITHUB_REPOSITORY:-wuxianggujun/TinaIDE}}"
TAG="${TINA_TOOLCHAIN_RELEASE_TAG:-toolchain-v0.2.4}"

if [ "$#" -eq 0 ]; then
  set -- arm64 x86_64
fi

read_prop() {
  local file="$1"
  local key="$2"
  sed -n "s/^${key}=//p" "$file" | head -n 1 | tr -d '\r'
}

expected_sha() {
  local sha_file="$1"
  local asset_name="$2"
  tr -d '\r' < "$sha_file" | awk -v asset="$asset_name" '$2 == asset { print $1; exit }'
}

restore_archive() {
  local asset_dir="$1"
  local archive="$2"
  local sha_file="$3"
  local source="$4"
  local target="${asset_dir}/${archive}"

  if [ ! -f "$sha_file" ]; then
    echo "ERROR: missing sha256 file: $sha_file" >&2
    exit 1
  fi

  local expected
  expected="$(expected_sha "$sha_file" "$archive")"
  if [ -z "$expected" ]; then
    echo "ERROR: $sha_file has no sha256 entry for $archive." >&2
    exit 1
  fi

  if [ -f "$target" ]; then
    local current
    current="$(sha256sum "$target" | awk '{ print $1 }')"
    if [ "$current" = "$expected" ]; then
      echo "tina-toolchain asset already valid: $target"
      return
    fi
  fi

  # New tools layers are versioned with the source checkout in Git LFS. The
  # existing LLVM base remains pinned to its original published release asset.
  if [ "$source" = "lfs" ]; then
    git lfs pull --include="$target" --exclude=""
    local restored
    restored="$(sha256sum "$target" | awk '{ print $1 }')"
    if [ "$restored" != "$expected" ]; then
      echo "ERROR: sha256 mismatch for LFS tools layer: $target" >&2
      exit 1
    fi
    echo "tina-toolchain LFS layer verified: $target"
    return
  fi

  local url="https://github.com/${REPO}/releases/download/${TAG}/${archive}"
  local tmp="${target}.download"

  echo "Downloading tina-toolchain asset: ${archive}"
  curl -fL \
    --retry 4 \
    --retry-all-errors \
    --connect-timeout 30 \
    --max-time 900 \
    -o "$tmp" \
    "$url"

  local actual
  actual="$(sha256sum "$tmp" | awk '{ print $1 }')"
  if [ "$actual" != "$expected" ]; then
    rm -f "$tmp"
    echo "ERROR: sha256 mismatch for $archive" >&2
    echo "expected: $expected" >&2
    echo "actual:   $actual" >&2
    exit 1
  fi

  mv "$tmp" "$target"
  ls -lh "$target"
}

restore_flavor() {
  local flavor="$1"
  local spec="app/src/${flavor}/assets/tina-toolchain/current.properties"
  if [ ! -f "$spec" ]; then
    echo "ERROR: missing tina-toolchain spec: $spec" >&2
    exit 1
  fi
  local full base tools sha_name asset_dir
  full="$(read_prop "$spec" "full")"
  base="$(read_prop "$spec" "base")"
  tools="$(read_prop "$spec" "tools")"
  sha_name="$(read_prop "$spec" "sha256")"
  asset_dir="$(dirname "$spec")"
  if [ -z "${full:-$base}" ] || [ -z "$sha_name" ]; then
    echo "ERROR: $spec must define full/base and sha256." >&2
    exit 1
  fi
  restore_archive "$asset_dir" "${full:-$base}" "${asset_dir}/${sha_name}" release
  if [ -z "$full" ] && [ -n "$tools" ]; then
    restore_archive "$asset_dir" "$tools" "${asset_dir}/${sha_name}" lfs
  fi
}

for flavor in "$@"; do
  restore_flavor "$flavor"
done
