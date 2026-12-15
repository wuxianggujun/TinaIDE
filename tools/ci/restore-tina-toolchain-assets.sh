#!/usr/bin/env bash
set -euo pipefail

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

  restore_verified_archive "$asset_dir" "$archive" "$expected"
}

restore_verified_archive() {
  local asset_dir="$1"
  local archive="$2"
  local expected="$3"
  local target="${asset_dir}/${archive}"
  if [[ ! "$archive" =~ ^[a-zA-Z0-9._-]+\.tar\.xz$ ]] || [[ ! "$expected" =~ ^[a-fA-F0-9]{64}$ ]]; then
    echo "ERROR: invalid archive name or sha256 in $asset_dir" >&2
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

  # Both layers belong to this source checkout. Never fall back to a release
  # archive with different contents when the pinned LFS object is unavailable.
  git lfs pull --include="$target" --exclude=""
  local restored
  restored="$(sha256sum "$target" | awk '{ print $1 }')"
  if [ "$restored" != "$expected" ]; then
    echo "ERROR: sha256 mismatch for LFS archive: $target" >&2
    exit 1
  fi
  echo "tina-toolchain LFS archive verified: $target"
}

restore_debugger() {
  local asset_dir="app/src/$1/assets/native-debugger"
  local spec="$asset_dir/current.properties"
  if [ ! -f "$spec" ]; then
    echo "ERROR: missing native debugger spec: $spec" >&2
    exit 1
  fi
  restore_verified_archive "$asset_dir" "$(read_prop "$spec" archive)" "$(read_prop "$spec" sha256)"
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
  restore_archive "$asset_dir" "${full:-$base}" "${asset_dir}/${sha_name}"
  if [ -z "$full" ] && [ -n "$tools" ]; then
    restore_archive "$asset_dir" "$tools" "${asset_dir}/${sha_name}"
  fi
}

for flavor in "$@"; do
  restore_flavor "$flavor"
  restore_debugger "$flavor"
done
