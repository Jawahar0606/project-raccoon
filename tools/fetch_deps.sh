#!/bin/sh
# Fetch the pinned third-party sources used by the build into third_party/ (never committed):
#   - dxvk-native (zlib, Direct3D 11 -> Vulkan) at tag native-1.9.2b
#   - SDL 3.2.12 (zlib, Android window/input/gamepad/audio)
#   - libadrenotools (BSD-2-Clause, custom Vulkan driver loader)
#   - stb_vorbis v1.25 (public domain / MIT, audio decoder)
#   - Banners Turnip R3 Android Adreno 710/720 test driver
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
TP=$ROOT/third_party

DXVK_REPO=https://github.com/Joshua-Ashton/dxvk-native.git
DXVK_TAG=native-1.9.2b

mkdir -p "$TP/dl"
cd "$TP"
get() { [ -s "$2" ] || curl -fsSL -o "$2" "$1"; }

if [ ! -d dxvk-native/.git ]; then
  git clone -q --depth 1 --branch "$DXVK_TAG" "$DXVK_REPO" dxvk-native
  echo "dxvk-native $DXVK_TAG"
fi

if [ ! -d dxvk-gplall/.git ]; then
  git clone -q --depth 1 --branch GPLALL-master-2.6.9 https://github.com/Digger1955/dxvk-all.git dxvk-gplall
  echo "dxvk-gplall GPLALL-master-2.6.9"
fi

# These three header directories are gitlinks, not files in the parent clone.
# Populate the exact revisions recorded by DXVK, including on cached checkouts.
# libdisplay-info is not required: prepare_269.py supplies the Android EDID stub.
git -C dxvk-gplall submodule update --init --recursive -- \
  include/native/directx include/vulkan include/spirv
for header in include/native/directx/d3dcommon.h \
              include/native/directx/d3d11.h \
              include/native/directx/dxgi.h \
              include/vulkan/include/vulkan/vulkan.h \
              include/vulkan/include/vulkan/vulkan_android.h \
              include/spirv/include/spirv/unified1/spirv.hpp; do
  [ -s "dxvk-gplall/$header" ] || {
    echo "ERROR: DXVK 2.6.9 required header missing: $header" >&2
    exit 1
  }
done
echo "DXVK 2.6.9 DirectX, Vulkan and SPIR-V header preflight PASS"

[ -d SDL3-3.2.12 ] || {
  get https://github.com/libsdl-org/SDL/releases/download/release-3.2.12/SDL3-3.2.12.tar.gz dl/SDL3-3.2.12.tar.gz
  tar xzf dl/SDL3-3.2.12.tar.gz
}

if [ ! -f libadrenotools/CMakeLists.txt ]; then
  echo "fetch libadrenotools"
  git clone -q --depth 1 --recursive https://github.com/bylaws/libadrenotools.git libadrenotools
fi

# runtime/src/vorbis.c includes this file directly. Pin source and verify it
# before starting expensive native/JIT compilation on a fresh runner.
STB_REV=033efa1bcb750136ac98e997d53833b758e0089b
STB_SHA=97a8febc738e6a29fafc8d8bc557c7f17ad3db7ba6544485f59395cc6008b764
mkdir -p stb
if ! printf '%s  %s\n' "$STB_SHA" stb/stb_vorbis.c | sha256sum -c - >/dev/null 2>&1; then
  curl -fsSL --retry 3 -o stb/stb_vorbis.c.tmp \
    "https://raw.githubusercontent.com/nothings/stb/$STB_REV/stb_vorbis.c"
  printf '%s  %s\n' "$STB_SHA" stb/stb_vorbis.c.tmp | sha256sum -c -
  mv stb/stb_vorbis.c.tmp stb/stb_vorbis.c
fi
printf '%s  %s\n' "$STB_SHA" stb/stb_vorbis.c | sha256sum -c -

mkdir -p turnip
ZIP=dl/Turnip-v27.0.0-20261225-r3-710-720-Test.zip
get https://github.com/The412Banner/Banners-Turnip/releases/download/v27.0.0-20261225-r3/Turnip-v27.0.0-20261225-r3-710-720-Test.zip "$ZIP"
echo "24a48ca4f86dc1aa8f7330b274ef8c272c0e2ab31c744862ea1d34aa8ddfd1d8  $ZIP" | sha256sum -c -
python3 - "$ZIP" <<'PY'
import hashlib, json, pathlib, struct, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    meta = [n for n in z.namelist() if pathlib.PurePosixPath(n).name == "meta.json"]
    assert len(meta) == 1, "Expected one Android driver metadata file"
    lib = json.loads(z.read(meta[0]))["libraryName"]
    matches = [n for n in z.namelist() if pathlib.PurePosixPath(n).name == lib]
    assert len(matches) == 1, "Driver library missing or ambiguous"
    data = z.read(matches[0])
    assert data[:6] == b'\x7fELF\x02\x01' and struct.unpack_from('<H', data, 18)[0] == 183, "Not ARM64 ELF"
    assert hashlib.sha256(data).hexdigest() == "2b57f098ce6f9f80ea256e7bc409e6a489e66983857ac606c2396cb52727fead", "Wrong driver binary"
    pathlib.Path("turnip/libvulkan_turnip.so").write_bytes(data)
PY
echo "third_party ready"
