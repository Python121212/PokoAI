#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
LLAMA_TAG=${LLAMA_TAG:-b11913}

prepare_repo() {
    local url=$1
    local destination=$2
    if [[ ! -d "$destination/.git" ]]; then
        git clone --depth 1 "$url" "$destination"
    fi
}

prepare_repo "https://github.com/ggml-org/llama.cpp.git" "$ROOT_DIR/native/llama.cpp"
if [[ ! -f "$ROOT_DIR/native/llama.cpp/.git/refs/tags/$LLAMA_TAG" ]] && ! git -C "$ROOT_DIR/native/llama.cpp" cat-file -e "$LLAMA_TAG^{commit}" 2>/dev/null; then
    git -C "$ROOT_DIR/native/llama.cpp" fetch --depth 1 origin "refs/tags/$LLAMA_TAG:refs/tags/$LLAMA_TAG"
fi
git -C "$ROOT_DIR/native/llama.cpp" checkout --detach "$LLAMA_TAG"

prepare_repo "https://github.com/KhronosGroup/Vulkan-Headers.git" "$ROOT_DIR/native/Vulkan-Headers"
prepare_repo "https://github.com/KhronosGroup/SPIRV-Headers.git" "$ROOT_DIR/native/SPIRV-Headers"

printf 'Prepared llama.cpp %s and Khronos headers in %s/native\n' "$LLAMA_TAG" "$ROOT_DIR"
