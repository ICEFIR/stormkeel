#!/bin/sh
# One-time per clone: enable standard Git LFS for Stormkeel's Cloudflare R2 endpoint.
#
# Anonymous downloads work with plain `git-lfs` once `.lfsconfig` is present (zero credentials, $0 R2 egress).
# Authenticated maintainer uploads read credentials from ~/.netrc, written by the private workspace.
set -eu
root=$(git rev-parse --show-toplevel)

command -v git-lfs >/dev/null || {
  echo "git-lfs not installed (Arch: sudo pacman -S git-lfs)" >&2
  exit 1
}

git lfs install --local

if [ -f "$root/.lfsconfig" ]; then
  url=$(git config -f "$root/.lfsconfig" --get lfs.url || true)
  if [ -n "$url" ]; then
    echo "Git LFS enabled locally -> ${url} (via .lfsconfig)"
    echo "Public downloads require zero credentials."
    exit 0
  fi
fi

echo "Git LFS hooks installed locally, but .lfsconfig is not yet configured."
echo "Restore .lfsconfig from main, or point lfs.url at your own LFS endpoint."
