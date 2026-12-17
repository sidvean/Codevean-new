#!/usr/bin/env bash
# ==============================================================================
# Codevean Offline C (TinyCC) & Python (CPython) Runtime Builder
# ------------------------------------------------------------------------------
# Cross-compiles self-contained Android PIE executables and stdlib archives for
# both arm64-v8a and armeabi-v7a (minSdk 24 / Android 7 through Android 16,
# targetSdk 36 W^X & 16 KB page-size compliant):
#   - app/src/main/jniLibs/<abi>/libtcc_cli.so
#   - app/src/main/assets/offline_c_runtime.zip
#   - app/src/main/jniLibs/<abi>/libpython3_cli.so
#   - app/src/main/jniLibs/<abi>/libpython3.so
#   - app/src/main/assets/offline_python_stdlib.zip
#
# Usage:
#   bash scripts/build_offline_runtimes.sh [--force] [--abi arm64-v8a,armeabi-v7a]
#
# Local/AI Studio builds remain fast and zero-setup without running this script;
# CI runs it (with actions/cache) right before assembleRelease.
# ==============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
JNI_ROOT="${REPO_ROOT}/app/src/main/jniLibs"
ASSETS_ROOT="${REPO_ROOT}/app/src/main/assets"

ANDROID_API="${ANDROID_API:-24}"
PYTHON_VERSION="${PYTHON_VERSION:-3.12.7}"
PYTHON_SHA256="${PYTHON_SHA256:-73ac8fe780227bf371add8373c3079f42a0dc62deff8d612cd15a618082ab623}"
PYTHON_MAJOR_MINOR="${PYTHON_VERSION%.*}"
TINYCC_REPO="${TINYCC_REPO:-https://repo.or.cz/tinycc.git}"
TINYCC_COMMIT="${TINYCC_COMMIT:-6b8bc7fc03fc49d4bbf85bf675b17a3eba4ff634}"

FORCE_REBUILD=0
ABIS_CSV="arm64-v8a,armeabi-v7a"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --force)
      FORCE_REBUILD=1
      shift
      ;;
    --abi)
      ABIS_CSV="${2:?Missing value for --abi}"
      shift 2
      ;;
    -h|--help)
      sed -n '2,22p' "$0"
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

IFS=',' read -r -a TARGET_ABIS <<< "${ABIS_CSV}"

artifacts_present() {
  [[ -f "${ASSETS_ROOT}/offline_c_runtime.zip" ]] || return 1
  [[ -f "${ASSETS_ROOT}/offline_python_stdlib.zip" ]] || return 1
  local zip_entries
  zip_entries="$(unzip -Z1 "${ASSETS_ROOT}/offline_c_runtime.zip" 2>/dev/null)" || return 1
  grep -q '^include/stdio\.h$' <<< "${zip_entries}" || return 1
  grep -q '^lib/runmain\.o$' <<< "${zip_entries}" || return 1
  local abi
  for abi in "${TARGET_ABIS[@]}"; do
    [[ -f "${JNI_ROOT}/${abi}/libtcc_cli.so" ]] || return 1
    [[ -f "${JNI_ROOT}/${abi}/libpython3_cli.so" ]] || return 1
    [[ -f "${JNI_ROOT}/${abi}/libpython3.so" ]] || return 1
    grep -q "^lib/${abi}/libtcc1\.a$" <<< "${zip_entries}" || return 1
    grep -q "^lib/${abi}/runmain\.o$" <<< "${zip_entries}" || return 1
  done
  return 0
}

if [[ "${FORCE_REBUILD}" -eq 0 ]] && artifacts_present; then
  echo "[offline-runtimes] All offline runtime artifacts already exist. Use --force to rebuild."
  exit 0
fi

# ------------------------------------------------------------------------------
# Tool & NDK discovery
# ------------------------------------------------------------------------------
for tool in git curl tar zip unzip make cc patchelf python3 sha256sum; do
  if ! command -v "${tool}" >/dev/null 2>&1; then
    echo "[offline-runtimes] ERROR: Required build tool '${tool}' is not installed." >&2
    exit 1
  fi
done

HOST_CC="$(command -v gcc || command -v cc)"

find_ndk() {
  if [[ -n "${ANDROID_NDK_HOME:-}" && -d "${ANDROID_NDK_HOME}" ]]; then
    echo "${ANDROID_NDK_HOME}"
    return 0
  fi
  if [[ -n "${ANDROID_NDK_ROOT:-}" && -d "${ANDROID_NDK_ROOT}" ]]; then
    echo "${ANDROID_NDK_ROOT}"
    return 0
  fi
  local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [[ -n "${sdk}" && -d "${sdk}/ndk" ]]; then
    local latest
    latest="$(find "${sdk}/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
    if [[ -n "${latest}" ]]; then
      echo "${latest}"
      return 0
    fi
  fi
  if [[ -n "${sdk}" && -d "${sdk}/ndk-bundle" ]]; then
    echo "${sdk}/ndk-bundle"
    return 0
  fi
  return 1
}

NDK_DIR="$(find_ndk || true)"
if [[ -z "${NDK_DIR}" ]]; then
  echo "[offline-runtimes] ERROR: Android NDK not found. Set ANDROID_NDK_HOME or install ndk via sdkmanager." >&2
  exit 1
fi

HOST_OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
HOST_ARCH="$(uname -m)"
TOOLCHAIN="${NDK_DIR}/toolchains/llvm/prebuilt/${HOST_OS}-${HOST_ARCH}"
if [[ ! -d "${TOOLCHAIN}" ]]; then
  TOOLCHAIN="$(find "${NDK_DIR}/toolchains/llvm/prebuilt" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
fi
SYSROOT="${TOOLCHAIN}/sysroot"
LLVM_AR="${TOOLCHAIN}/bin/llvm-ar"
LLVM_RANLIB="${TOOLCHAIN}/bin/llvm-ranlib"
LLVM_STRIP="${TOOLCHAIN}/bin/llvm-strip"
LLVM_NM="${TOOLCHAIN}/bin/llvm-nm"
LLVM_READELF="${TOOLCHAIN}/bin/llvm-readelf"

if [[ ! -d "${SYSROOT}" ]]; then
  echo "[offline-runtimes] ERROR: NDK sysroot not found under ${TOOLCHAIN}" >&2
  exit 1
fi

JOBS="$(nproc 2>/dev/null || echo 4)"
WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/codevean-offline-runtimes.XXXXXX")"
trap 'rm -rf "${WORK_DIR}"' EXIT

mkdir -p "${ASSETS_ROOT}"
for abi in "${TARGET_ABIS[@]}"; do
  mkdir -p "${JNI_ROOT}/${abi}"
done

echo "[offline-runtimes] Using NDK: ${NDK_DIR} (API ${ANDROID_API}, jobs=${JOBS}, host_cc=${HOST_CC})"
echo "[offline-runtimes] Target ABIs: ${TARGET_ABIS[*]}"

# ------------------------------------------------------------------------------
# ABI configuration helper
# ------------------------------------------------------------------------------
configure_abi_vars() {
  local abi="$1"
  case "${abi}" in
    arm64-v8a)
      ABI_TRIPLE="aarch64-linux-android"
      ABI_CLANG="${TOOLCHAIN}/bin/aarch64-linux-android${ANDROID_API}-clang"
      ABI_CXX="${TOOLCHAIN}/bin/aarch64-linux-android${ANDROID_API}-clang++"
      ABI_TCC_CPU="arm64"
      ABI_SYS_LIBPATH="/system/lib64:/vendor/lib64"
      ABI_EXTRA_CFLAGS=""
      ABI_EXTRA_LDFLAGS="-Wl,-z,max-page-size=16384"
      ABI_ELF_MACHINE="AArch64"
      ;;
    armeabi-v7a)
      ABI_TRIPLE="arm-linux-androideabi"
      ABI_CLANG="${TOOLCHAIN}/bin/armv7a-linux-androideabi${ANDROID_API}-clang"
      ABI_CXX="${TOOLCHAIN}/bin/armv7a-linux-androideabi${ANDROID_API}-clang++"
      ABI_TCC_CPU="arm"
      ABI_SYS_LIBPATH="/system/lib:/vendor/lib"
      ABI_EXTRA_CFLAGS="-march=armv7-a -mfloat-abi=softfp -mfpu=vfpv3-d16"
      ABI_EXTRA_LDFLAGS="-Wl,--fix-cortex-a8"
      ABI_ELF_MACHINE="ARM"
      ;;
    *)
      echo "[offline-runtimes] ERROR: Unsupported ABI '${abi}'" >&2
      exit 1
      ;;
  esac
}

verify_elf_binary() {
  local bin_path="$1"
  local expected_machine="$2"
  local header
  header="$("${LLVM_READELF}" -h "${bin_path}")"
  if ! grep -q "Machine:.*${expected_machine}" <<< "${header}"; then
    echo "[offline-runtimes] ERROR: ${bin_path} is not a valid ${expected_machine} ELF binary:" >&2
    echo "${header}" >&2
    exit 1
  fi
}

# ------------------------------------------------------------------------------
# 1. TinyCC (pinned commit) -> libtcc_cli.so + offline_c_runtime.zip
# ------------------------------------------------------------------------------
build_tinycc() {
  echo "[offline-runtimes] === Building TinyCC (${TINYCC_COMMIT}) ==="
  local tcc_src="${WORK_DIR}/tinycc-src"
  local c_stage="${WORK_DIR}/offline_c_stage"
  mkdir -p "${c_stage}/include" "${c_stage}/lib"

  rm -rf "${tcc_src}"
  mkdir -p "${tcc_src}"
  git -C "${tcc_src}" init -q
  git -C "${tcc_src}" remote add origin "${TINYCC_REPO}"
  if ! git -C "${tcc_src}" fetch --depth 1 origin "${TINYCC_COMMIT}" 2>/dev/null; then
    git -C "${tcc_src}" fetch origin
  fi
  git -C "${tcc_src}" checkout --detach "${TINYCC_COMMIT}"
  local actual_tcc_commit
  actual_tcc_commit="$(git -C "${tcc_src}" rev-parse HEAD)"
  if [[ "${actual_tcc_commit}" != "${TINYCC_COMMIT}" ]]; then
    echo "[offline-runtimes] ERROR: TinyCC commit mismatch (expected ${TINYCC_COMMIT}, got ${actual_tcc_commit})" >&2
    exit 1
  fi

  # Copy TinyCC's own builtin compiler headers (stdarg.h, stddef.h, stdbool.h, float.h, tcclib.h...)
  if [[ -d "${tcc_src}/include" ]]; then
    cp -a "${tcc_src}/include/." "${c_stage}/include/"
  fi

  # Copy Android NDK Bionic standard C headers (common + android/{versioning,api-level}.h)
  # Keep android/ because <sys/cdefs.h> (included by <stdio.h>, <stdlib.h>, etc.) requires
  # <android/versioning.h> and <android/api-level.h>. Exclude C++ STL and heavy GPU/media headers.
  (
    cd "${SYSROOT}/usr/include"
    find . -maxdepth 1 -mindepth 1 \
      ! -name "c++" \
      ! -name "vulkan" \
      ! -name "GLES*" \
      ! -name "EGL" \
      ! -name "KHR" \
      ! -name "SLES" \
      ! -name "OMXAL" \
      ! -name "media" \
      ! -name "camera" \
      ! -name "aaudio" \
      ! -name "amidi" \
      ! -name "aarch64-linux-android" \
      ! -name "arm-linux-androideabi" \
      ! -name "i686-linux-android" \
      ! -name "x86_64-linux-android" \
      ! -name "riscv64-linux-android" \
      -exec cp -a {} "${c_stage}/include/" \;
  )

  # Keep TinyCC compiler headers overriding Bionic copies where needed (stdarg.h, stddef.h, float.h)
  if [[ -d "${tcc_src}/include" ]]; then
    cp -af "${tcc_src}/include/." "${c_stage}/include/"
  fi

  # Sanity check essential Bionic headers required by <stdio.h> / fopen()
  for req_hdr in stdio.h stdlib.h string.h math.h sys/cdefs.h android/versioning.h android/api-level.h; do
    if [[ ! -f "${c_stage}/include/${req_hdr}" ]]; then
      echo "[offline-runtimes] ERROR: Required Bionic C header missing: ${req_hdr}" >&2
      exit 1
    fi
  done

  # Android NDK 27's <bits/ioctl.h> (included by <unistd.h> and <sys/ioctl.h>) declares two
  # Clang __overloadable signatures of ioctl(int, int, ...) and ioctl(int, unsigned, ...).
  # TinyCC does not support Clang's overloadable attribute and rejects the second declaration
  # as an incompatible redefinition. Guard it cleanly for __TINYC__.
  if [[ -f "${c_stage}/include/bits/ioctl.h" ]]; then
    python3 - "${c_stage}/include/bits/ioctl.h" <<'PY'
import sys
path = sys.argv[1]
with open(path, "r", encoding="utf-8") as f:
    original = f.read()
if "CODEVEAN_TINYC_IOCTL_GUARD" not in original:
    wrapped = (
        "/* CODEVEAN_TINYC_IOCTL_GUARD */\n"
        "#if defined(__TINYC__)\n"
        "#pragma once\n"
        "#include <sys/cdefs.h>\n"
        "__BEGIN_DECLS\n"
        "int ioctl(int __fd, int __op, ...);\n"
        "__END_DECLS\n"
        "#else\n"
        + original
        + "\n#endif\n"
    )
    with open(path, "w", encoding="utf-8") as f:
        f.write(wrapped)
PY
  fi

  # Android Bionic builds pthreads directly into libc.so (there is no separate libpthread.so).
  # TinyCC's Makefile/configure detects Target OS=Linux and appends -lpthread, which fails ld.lld
  # on Android NDK. Strip -lpthread from the temporary TinyCC source Makefile.
  if [[ -f "${tcc_src}/Makefile" ]]; then
    sed -i -E 's/[[:space:]]*-lpthread([^[:alnum:]_-]|$)/\1/g' "${tcc_src}/Makefile"
  fi

  local abi
  for abi in "${TARGET_ABIS[@]}"; do
    configure_abi_vars "${abi}"
    echo "[offline-runtimes] Building TinyCC for ${abi}..."
    local tcc_build="${WORK_DIR}/tinycc-build-${abi}"
    rm -rf "${tcc_build}"
    mkdir -p "${tcc_build}"

    # Copy ABI-specific Bionic headers (asm/*) into include/<abi>/
    mkdir -p "${c_stage}/include/${abi}" "${c_stage}/lib/${abi}"
    if [[ -d "${SYSROOT}/usr/include/${ABI_TRIPLE}" ]]; then
      cp -a "${SYSROOT}/usr/include/${ABI_TRIPLE}/." "${c_stage}/include/${abi}/"
    fi

    # Bundle tiny NDK API-24 ELF stub shared libs (libc.so, libm.so, libdl.so) into lib/<abi>/
    # so `tcc -run -lm` resolves Bionic/math symbols cleanly from app filesDir without needing
    # direct filesystem reads of /apex/... on Android 10–16 (DT_SONAME still dlopens system libc/libm).
    local ndk_api_lib="${SYSROOT}/usr/lib/${ABI_TRIPLE}/${ANDROID_API}"
    local stub_lib
    for stub_lib in libc.so libm.so libdl.so; do
      if [[ -f "${ndk_api_lib}/${stub_lib}" ]]; then
        cp -f "${ndk_api_lib}/${stub_lib}" "${c_stage}/lib/${abi}/${stub_lib}"
      else
        echo "[offline-runtimes] ERROR: Missing NDK API ${ANDROID_API} stub ${ndk_api_lib}/${stub_lib}" >&2
        exit 1
      fi
    done

    (
      cd "${tcc_build}"
      local extra_cfg_flags=()
      if grep -q -- '--config-pthread' "${tcc_src}/configure"; then
        extra_cfg_flags+=(--config-pthread=no)
      fi
      # Keep --sysroot empty so TinyCC does NOT bake the CI runner's NDK host path into libtcc_cli.so;
      # NDK Clang already uses its built-in sysroot automatically.
      "${tcc_src}/configure" \
        --cpu="${ABI_TCC_CPU}" \
        --triplet="${ABI_TRIPLE}" \
        --cc="${ABI_CLANG}" \
        --ar="${LLVM_AR}" \
        --strip="${LLVM_STRIP}" \
        --sysroot="" \
        --libpaths="${ABI_SYS_LIBPATH}" \
        --extra-cflags="-fPIE -O2 ${ABI_EXTRA_CFLAGS} -DTCC_ANDROID" \
        --extra-ldflags="-pie ${ABI_EXTRA_LDFLAGS} -lm -ldl" \
        --config-bcheck=no \
        --config-backtrace=no \
        --config-uClibc=no \
        --config-musl=no \
        "${extra_cfg_flags[@]}"

      # Ensure neither -lpthread nor -lrt remains in config.mak for Android Bionic linking
      if [[ -f "${tcc_build}/config.mak" ]]; then
        sed -i -E 's/[[:space:]]*-l(pthread|rt)([^[:alnum:]_-]|$)/\2/g' "${tcc_build}/config.mak"
      fi

      # Pre-build host c2str.exe and generate tccdefs_.h using the HOST C compiler so
      # TinyCC's Makefile never builds c2str.exe with the Android cross-compiler and
      # tries to execute an ARM binary on the x86_64 CI runner.
      "${HOST_CC}" -O2 -DC2STR "${tcc_src}/conftest.c" -o "${tcc_build}/c2str.exe"
      "${tcc_build}/c2str.exe" "${tcc_src}/include/tccdefs.h" "${tcc_build}/tccdefs_.h"
      touch -c "${tcc_build}/c2str.exe" "${tcc_build}/tccdefs_.h"

      # Build the tcc PIE executable itself (libtcc1.a is cross-compiled with Clang below)
      make -j"${JOBS}" tcc LIBS="-lm -ldl"
    )

    cp -f "${tcc_build}/tcc" "${JNI_ROOT}/${abi}/libtcc_cli.so"
    "${LLVM_STRIP}" --strip-unneeded "${JNI_ROOT}/${abi}/libtcc_cli.so" || true
    chmod 0755 "${JNI_ROOT}/${abi}/libtcc_cli.so"
    verify_elf_binary "${JNI_ROOT}/${abi}/libtcc_cli.so" "${ABI_ELF_MACHINE}"
    if "${LLVM_READELF}" -d "${JNI_ROOT}/${abi}/libtcc_cli.so" | grep -q "libpthread"; then
      echo "[offline-runtimes] ERROR: ${JNI_ROOT}/${abi}/libtcc_cli.so unexpectedly links libpthread!" >&2
      exit 1
    fi

    # Cross-compile libtcc1.a with NDK Clang so we never attempt to execute target tcc on host
    local libtcc_obj_dir="${WORK_DIR}/libtcc1-obj-${abi}"
    mkdir -p "${libtcc_obj_dir}"
    local lib_objs=()
    local src_candidates=(
      "${tcc_src}/lib/libtcc1.c"
      "${tcc_src}/lib/armeabi.c"
      "${tcc_src}/lib/alloca-arm.S"
      "${tcc_src}/lib/armflush.c"
      "${tcc_src}/lib/va_list.c"
      "${tcc_src}/lib/dsohandle.c"
    )
    local src_file base_name obj_file
    for src_file in "${src_candidates[@]}"; do
      [[ -f "${src_file}" ]] || continue
      base_name="$(basename "${src_file}")"
      # Skip arch-mismatched runtime files
      if [[ "${abi}" == "arm64-v8a" && "${base_name}" == *"arm"* ]]; then
        continue
      fi
      if [[ "${abi}" == "armeabi-v7a" && "${base_name}" == "va_list.c" ]]; then
        continue
      fi
      obj_file="${libtcc_obj_dir}/${base_name}.o"
      if "${ABI_CLANG}" -O2 -fPIC ${ABI_EXTRA_CFLAGS} -I"${tcc_build}" -I"${tcc_src}" -I"${tcc_src}/include" \
          -c "${src_file}" -o "${obj_file}"; then
        lib_objs+=("${obj_file}")
      else
        echo "[offline-runtimes] WARN: Skipped optional runtime helper ${base_name} for ${abi}" >&2
      fi
    done

    if [[ "${#lib_objs[@]}" -eq 0 ]]; then
      echo "[offline-runtimes] ERROR: Failed to build any object files for libtcc1.a (${abi})" >&2
      exit 1
    fi
    "${LLVM_AR}" rcs "${c_stage}/lib/${abi}/libtcc1.a" "${lib_objs[@]}"

    # Cross-compile runmain.o with NDK Clang so TinyCC -run finds _runmain on device
    local runmain_obj="${c_stage}/lib/${abi}/runmain.o"
    "${ABI_CLANG}" -O2 -fPIC ${ABI_EXTRA_CFLAGS} \
      -I"${tcc_build}" -I"${tcc_src}" -I"${tcc_src}/include" \
      -c "${tcc_src}/lib/runmain.c" -o "${runmain_obj}"
    if [[ ! -s "${runmain_obj}" ]]; then
      echo "[offline-runtimes] ERROR: Failed to build ${runmain_obj}" >&2
      exit 1
    fi
    if [[ -x "${LLVM_NM}" ]]; then
      if ! "${LLVM_NM}" -g --defined-only "${runmain_obj}" | grep -qE '[[:space:]]_runmain$'; then
        echo "[offline-runtimes] ERROR: _runmain symbol missing in ${runmain_obj}" >&2
        "${LLVM_NM}" "${runmain_obj}" >&2 || true
        exit 1
      fi
    elif ! "${LLVM_READELF}" -s "${runmain_obj}" | grep -q '_runmain'; then
      echo "[offline-runtimes] ERROR: _runmain symbol missing in ${runmain_obj}" >&2
      exit 1
    fi
  done

  # Provide top-level libtcc1.a and runmain.o fallbacks alongside ABI-specific subdirs
  if [[ -f "${c_stage}/lib/arm64-v8a/libtcc1.a" ]]; then
    cp -f "${c_stage}/lib/arm64-v8a/libtcc1.a" "${c_stage}/lib/libtcc1.a"
  fi
  if [[ -f "${c_stage}/lib/arm64-v8a/runmain.o" ]]; then
    cp -f "${c_stage}/lib/arm64-v8a/runmain.o" "${c_stage}/lib/runmain.o"
  else
    local first_abi_runmain="${c_stage}/lib/${TARGET_ABIS[0]}/runmain.o"
    if [[ -f "${first_abi_runmain}" ]]; then
      cp -f "${first_abi_runmain}" "${c_stage}/lib/runmain.o"
    fi
  fi

  # CI Smoke Test: Build host cross-tcc (arm64-tcc / arm-tcc) and compile a real C program
  # exercising fopen/fprintf/fgets/fread/fwrite/fseek/fclose/remove/rename, stdio, stdlib,
  # string, math, time, POSIX file ops, va_list, and 64-bit arithmetic against the exact
  # staged Bionic headers so header/macro issues are caught at build time.
  echo "[offline-runtimes] Running TinyCC cross-compile smoke test against staged Bionic headers..."
  local tcc_cross_dir="${WORK_DIR}/tinycc-host-cross"
  mkdir -p "${tcc_cross_dir}"
  cat > "${tcc_cross_dir}/smoke_test.c" <<'EOF'
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <ctype.h>
#include <stdbool.h>
#include <stdint.h>
#include <inttypes.h>
#include <stdarg.h>
#include <float.h>
#include <limits.h>
#include <assert.h>
#include <errno.h>
#include <time.h>
#include <unistd.h>
#include <fcntl.h>
#include <signal.h>
#include <dirent.h>
#include <sys/types.h>
#include <sys/stat.h>
#include <sys/select.h>

__attribute__((constructor))
static void __codevean_smoke_init(void) {
    setvbuf(stdout, NULL, _IONBF, 0);
}

static int format_sum(char *buf, size_t n, const char *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    int r = vsnprintf(buf, n, fmt, ap);
    va_end(ap);
    return r;
}

int main(void) {
    FILE *fp = fopen("codevean_smoke.txt", "w+");
    if (!fp) {
        perror("fopen");
        return 1;
    }
    fprintf(fp, "sqrt=%.2f pow=%.2f\n", sqrt(16.0), pow(2.0, 8.0));
    fflush(fp);
    rewind(fp);

    char line[128];
    if (!fgets(line, sizeof(line), fp)) {
        fclose(fp);
        return 2;
    }
    fseek(fp, 0, SEEK_END);
    long sz = ftell(fp);
    fclose(fp);

    char msg[128];
    format_sum(msg, sizeof(msg), "len=%ld text=%s", sz, line);
    int64_t big = 1000000000000LL;
    int64_t q = big / 37LL;
    struct timeval tv = {0, 0};
    fd_set rfds;
    FD_ZERO(&rfds);
    FD_SET(STDIN_FILENO, &rfds);
    int ready = select(STDIN_FILENO + 1, &rfds, NULL, NULL, &tv);
    printf("%s %" PRId64 " %d %d\n", msg, q, toupper('c'), ready);
    remove("codevean_smoke.txt");
    return 0;
}
EOF

  (
    cd "${tcc_cross_dir}"
    "${tcc_src}/configure" \
      --cc="${HOST_CC}" \
      --enable-cross \
      --config-bcheck=no \
      --config-backtrace=no >/dev/null
    for abi in "${TARGET_ABIS[@]}"; do
      local cross_bin=""
      if [[ "${abi}" == "arm64-v8a" ]]; then
        make -j"${JOBS}" arm64-tcc >/dev/null
        cross_bin="./arm64-tcc"
      elif [[ "${abi}" == "armeabi-v7a" ]]; then
        make -j"${JOBS}" arm-tcc >/dev/null
        cross_bin="./arm-tcc"
      fi
      if [[ -n "${cross_bin}" && -x "${cross_bin}" ]]; then
        "${cross_bin}" \
          -B"${c_stage}/lib/${abi}" \
          -D__ANDROID__ \
          -D__ANDROID_API__="${ANDROID_API}" \
          -U_FORTIFY_SOURCE \
          -D_FORTIFY_SOURCE=0 \
          -D_Nonnull= \
          -D_Nullable= \
          -D_Null_unspecified= \
          -I"${c_stage}/include" \
          -isystem "${c_stage}/include" \
          -I"${c_stage}/include/${abi}" \
          -c "${tcc_cross_dir}/smoke_test.c" \
          -o "${tcc_cross_dir}/smoke_${abi}.o"
        echo "[offline-runtimes] Smoke test PASSED for ${abi} (${cross_bin} compiled fopen/stdio/math/POSIX cleanly)."
      fi
    done
  )

  test -f "${c_stage}/include/stdio.h" || {
    echo "[offline-runtimes] ERROR: ${c_stage}/include/stdio.h missing before packing offline_c_runtime.zip" >&2
    exit 1
  }
  (cd "${c_stage}" && rm -f "${ASSETS_ROOT}/offline_c_runtime.zip" && zip -q -r "${ASSETS_ROOT}/offline_c_runtime.zip" include lib)
  local c_zip_entries
  c_zip_entries="$(unzip -Z1 "${ASSETS_ROOT}/offline_c_runtime.zip")"
  if ! grep -q '^include/stdio\.h$' <<< "${c_zip_entries}"; then
    echo "[offline-runtimes] ERROR: include/stdio.h missing inside ${ASSETS_ROOT}/offline_c_runtime.zip" >&2
    exit 1
  fi
  if ! grep -q '^lib/runmain\.o$' <<< "${c_zip_entries}"; then
    echo "[offline-runtimes] ERROR: lib/runmain.o missing inside ${ASSETS_ROOT}/offline_c_runtime.zip" >&2
    exit 1
  fi
  for abi in "${TARGET_ABIS[@]}"; do
    if ! grep -q "^lib/${abi}/runmain\.o$" <<< "${c_zip_entries}"; then
      echo "[offline-runtimes] ERROR: lib/${abi}/runmain.o missing inside ${ASSETS_ROOT}/offline_c_runtime.zip" >&2
      exit 1
    fi
  done
  echo "[offline-runtimes] Packed ${ASSETS_ROOT}/offline_c_runtime.zip ($(du -h "${ASSETS_ROOT}/offline_c_runtime.zip" | cut -f1))"
}

# ------------------------------------------------------------------------------
# 2. CPython 3.12 -> libpython3_cli.so + libpython3.so + offline_python_stdlib.zip
# ------------------------------------------------------------------------------
build_cpython() {
  echo "[offline-runtimes] === Building CPython ${PYTHON_VERSION} ==="
  local py_tgz="${WORK_DIR}/Python-${PYTHON_VERSION}.tgz"
  local py_src="${WORK_DIR}/Python-${PYTHON_VERSION}"
  local host_py_build="${WORK_DIR}/python-host-build"
  local host_py_prefix="${WORK_DIR}/python-host-prefix"

  curl -fsSL "https://www.python.org/ftp/python/${PYTHON_VERSION}/Python-${PYTHON_VERSION}.tgz" -o "${py_tgz}"
  echo "${PYTHON_SHA256}  ${py_tgz}" | sha256sum -c -
  tar -xzf "${py_tgz}" -C "${WORK_DIR}"

  # Build complete matching host Python needed by --with-build-python (for _freeze_module & install)
  mkdir -p "${host_py_build}"
  (
    cd "${host_py_build}"
    "${py_src}/configure" \
      --prefix="${host_py_prefix}" \
      --disable-test-modules \
      --without-ensurepip \
      --quiet
    make -j"${JOBS}"
  )
  local host_python_bin="${host_py_build}/python"

  local build_triple
  build_triple="$("${py_src}/config.guess")"

  local stdlib_staged=0
  local py_stdlib_stage="${WORK_DIR}/offline_python_stage"

  local abi
  for abi in "${TARGET_ABIS[@]}"; do
    configure_abi_vars "${abi}"
    echo "[offline-runtimes] Cross-compiling CPython ${PYTHON_VERSION} for ${abi}..."
    local py_build="${WORK_DIR}/python-build-${abi}"
    local py_install="${WORK_DIR}/python-install-${abi}"
    rm -rf "${py_build}" "${py_install}"
    mkdir -p "${py_build}" "${py_install}"

    local config_site="${py_build}/config.site"
    cat > "${config_site}" <<'EOF'
ac_cv_file__dev_ptmx=yes
ac_cv_file__dev_ptc=no
ac_cv_buggy_getaddrinfo=no
ac_cv_have_long_long_format=yes
ac_cv_working_tzset=yes
ac_cv_func_gethostbyname_r=no
ac_cv_func_faccessat=yes
ac_cv_little_endian_double=yes
EOF

    (
      cd "${py_build}"
      # NOTE: Do NOT put -pie in LDFLAGS when --enable-shared is used; Clang/LLD rejects
      # combining -pie and -shared when linking libpython3.12.so. Android NDK Clang API 24+
      # automatically links executables as PIE and shared libraries as PIC.
      # Disable host pkg-config so x86_64 runner libraries (liblzma, libbz2, libffi, libssl,
      # sqlite3, etc.) are never misdetected as available in the Android NDK sysroot.
      CONFIG_SITE="${config_site}" \
      PKG_CONFIG=false \
      PKG_CONFIG_LIBDIR="" \
      PKG_CONFIG_PATH="" \
      CC="${ABI_CLANG}" \
      CXX="${ABI_CXX}" \
      AR="${LLVM_AR}" \
      RANLIB="${LLVM_RANLIB}" \
      READELF="${LLVM_READELF}" \
      CFLAGS="-fPIC -O2 ${ABI_EXTRA_CFLAGS}" \
      LDFLAGS="${ABI_EXTRA_LDFLAGS} -Wl,-rpath,\$ORIGIN -lm -lz" \
      "${py_src}/configure" \
        --host="${ABI_TRIPLE}" \
        --build="${build_triple}" \
        --prefix="/usr" \
        --with-build-python="${host_python_bin}" \
        --enable-shared \
        --without-ensurepip \
        --disable-test-modules \
        --without-doc-strings \
        --disable-ipv6 \
        --quiet

      # Promote safe NDK-only stdlib C extension modules from CPython's own generated
      # Modules/Setup.stdlib into Modules/Setup.local as *static* so they are compiled
      # directly into libpython3.so (zero dlopen() from filesDir on Android 10-16 W^X),
      # and disable all remaining shared extensions (e.g. _lzma, _bz2, _ssl, _ctypes,
      # _sqlite3, _curses) whose external libraries are not in Android NDK and whose
      # dynamic .so outputs are stripped from lib-dynload anyway.
      python3 - "${py_build}/Modules/Setup.stdlib" "${py_build}/Modules/Setup.local" <<'PY'
import os, sys

stdlib_path, local_path = sys.argv[1], sys.argv[2]
allowlist = {
    "array", "_asyncio", "_bisect", "_csv", "_datetime", "_decimal",
    "_heapq", "_json", "_opcode", "_pickle", "_queue",
    "_random", "_statistics", "_struct", "_typing", "binascii", "cmath",
    "fcntl", "math", "pyexpat", "select", "unicodedata", "zlib",
    "_md5", "_sha1", "_sha2", "_sha3", "_blake2", "_socket", "mmap",
    "termios", "resource", "_posixsubprocess", "_contextvars",
}

static_lines = ["*static*"]
disabled_mods = []
updated_stdlib = []
if os.path.isfile(stdlib_path):
    with open(stdlib_path, "r", encoding="utf-8") as f:
        for raw in f:
            line = raw.strip()
            if line and not line.startswith("#") and not line.startswith("*"):
                mod_name = line.split()[0]
                if mod_name in allowlist:
                    static_lines.append(line)
                    updated_stdlib.append(f"# promoted to Setup.local: {raw}")
                else:
                    disabled_mods.append(mod_name)
                    updated_stdlib.append(f"# disabled for Android NDK: {raw}")
                continue
            updated_stdlib.append(raw)
    with open(stdlib_path, "w", encoding="utf-8") as f:
        f.writelines(updated_stdlib)

local_content = list(static_lines)
if disabled_mods:
    local_content.append("")
    local_content.append("*disabled*")
    local_content.extend(disabled_mods)

with open(local_path, "w", encoding="utf-8") as f:
    f.write("\n".join(local_content) + "\n")
print(
    f"[offline-runtimes] Promoted {len(static_lines) - 1} stdlib modules to *static* "
    f"and disabled {len(disabled_mods)} non-NDK shared modules in Modules/Setup.local."
)
PY

      # Regenerate Makefile & Modules/config.c via makesetup without clobbering edited Setup.stdlib
      make Makefile
      make -j"${JOBS}"
      make DESTDIR="${py_install}" install
    )

    local built_so
    built_so="$(find "${py_install}/usr/lib" -maxdepth 1 -name "libpython${PYTHON_MAJOR_MINOR}.so*" -type f | head -n 1)"
    if [[ -z "${built_so}" ]]; then
      echo "[offline-runtimes] ERROR: Could not locate libpython${PYTHON_MAJOR_MINOR}.so for ${abi}" >&2
      exit 1
    fi

    local built_bin
    built_bin="${py_install}/usr/bin/python${PYTHON_MAJOR_MINOR}"
    if [[ ! -f "${built_bin}" ]]; then
      built_bin="${py_build}/python"
    fi

    local out_so="${JNI_ROOT}/${abi}/libpython3.so"
    local out_cli="${JNI_ROOT}/${abi}/libpython3_cli.so"
    cp -f "${built_so}" "${out_so}"
    cp -f "${built_bin}" "${out_cli}"

    # Normalize SONAME and DT_NEEDED so Android's dynamic linker resolves libpython3.so
    # cleanly inside applicationInfo.nativeLibraryDir without versioned symlinks.
    local orig_soname
    orig_soname="$("${LLVM_READELF}" -d "${out_so}" | awk -F'[][]' '/SONAME/ {print $2; exit}')"
    patchelf --set-soname "libpython3.so" "${out_so}"
    if [[ -n "${orig_soname}" && "${orig_soname}" != "libpython3.so" ]]; then
      patchelf --replace-needed "${orig_soname}" "libpython3.so" "${out_cli}"
    fi
    # Also replace any unversioned libpython3.12.so reference if present
    if "${LLVM_READELF}" -d "${out_cli}" | grep -q "libpython${PYTHON_MAJOR_MINOR}\.so"; then
      local extra_needed
      extra_needed="$("${LLVM_READELF}" -d "${out_cli}" | awk -F'[][]' "/NEEDED.*libpython${PYTHON_MAJOR_MINOR}/ {print \$2; exit}")"
      if [[ -n "${extra_needed}" && "${extra_needed}" != "libpython3.so" ]]; then
        patchelf --replace-needed "${extra_needed}" "libpython3.so" "${out_cli}"
      fi
    fi
    patchelf --set-rpath '$ORIGIN' "${out_cli}" || true

    "${LLVM_STRIP}" --strip-unneeded "${out_so}" || true
    "${LLVM_STRIP}" --strip-unneeded "${out_cli}" || true
    chmod 0755 "${out_so}" "${out_cli}"

    verify_elf_binary "${out_so}" "${ABI_ELF_MACHINE}"
    verify_elf_binary "${out_cli}" "${ABI_ELF_MACHINE}"
    if ! "${LLVM_READELF}" -d "${out_cli}" | grep -q "\[libpython3\.so\]"; then
      echo "[offline-runtimes] ERROR: ${out_cli} does not reference libpython3.so in DT_NEEDED" >&2
      "${LLVM_READELF}" -d "${out_cli}" >&2
      exit 1
    fi

    # Package pruned pure-Python stdlib once (shared across ABIs)
    if [[ "${stdlib_staged}" -eq 0 ]]; then
      rm -rf "${py_stdlib_stage}"
      mkdir -p "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}"
      cp -a "${py_install}/usr/lib/python${PYTHON_MAJOR_MINOR}/." \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/"

      # Prune heavy/unused directories, bytecode caches, and dynamic .so modules
      rm -rf \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/test" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/tests" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/tkinter" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/turtledemo" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/turtle.py" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/idlelib" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/ensurepip" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/venv" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/pydoc_data" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/distutils" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/lib2to3" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/unittest/test" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/ctypes/test" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/sqlite3" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/curses" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/dbm" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}/lib-dynload" \
        "${py_stdlib_stage}/lib/python${PYTHON_MAJOR_MINOR}"/config-*

      find "${py_stdlib_stage}" -type d -name "__pycache__" -exec rm -rf {} +
      find "${py_stdlib_stage}" -type f \( -name "*.pyc" -o -name "*.pyo" -o -name "*.a" -o -name "*.so" -o -name "*.exe" \) -delete

      rm -f "${ASSETS_ROOT}/offline_python_stdlib.zip"
      (
        cd "${py_stdlib_stage}"
        zip -rq -9 "${ASSETS_ROOT}/offline_python_stdlib.zip" lib
      )
      echo "[offline-runtimes] Packed ${ASSETS_ROOT}/offline_python_stdlib.zip ($(du -h "${ASSETS_ROOT}/offline_python_stdlib.zip" | cut -f1))"
      stdlib_staged=1
    fi
  done
}

build_tinycc
build_cpython

echo "[offline-runtimes] Completed successfully:"
for abi in "${TARGET_ABIS[@]}"; do
  ls -lh "${JNI_ROOT}/${abi}/libtcc_cli.so" \
         "${JNI_ROOT}/${abi}/libpython3_cli.so" \
         "${JNI_ROOT}/${abi}/libpython3.so"
done
ls -lh "${ASSETS_ROOT}/offline_c_runtime.zip" "${ASSETS_ROOT}/offline_python_stdlib.zip"
