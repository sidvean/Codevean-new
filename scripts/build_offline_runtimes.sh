#!/usr/bin/env bash
# ==============================================================================
# Codevean Offline C (TinyCC) & Python (CPython) Runtime Builder
# ------------------------------------------------------------------------------
# Cross-compiles self-contained Android PIE executables and stdlib archives for
# both arm64-v8a and armeabi-v7a (minSdk 24 / Android 7 through Android 16,
# targetSdk 36 W^X & 16 KB page-size compliant):
#   - app/src/main/jniLibs/<abi>/libtcc_cli.so
#   - app/src/main/assets/offline_c_runtime.tar.gz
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
PYTHON_MAJOR_MINOR="${PYTHON_VERSION%.*}"
TINYCC_REPO="${TINYCC_REPO:-https://repo.or.cz/tinycc.git}"
TINYCC_BRANCH="${TINYCC_BRANCH:-mob}"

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
  [[ -f "${ASSETS_ROOT}/offline_c_runtime.tar.gz" ]] || return 1
  [[ -f "${ASSETS_ROOT}/offline_python_stdlib.zip" ]] || return 1
  local abi
  for abi in "${TARGET_ABIS[@]}"; do
    [[ -f "${JNI_ROOT}/${abi}/libtcc_cli.so" ]] || return 1
    [[ -f "${JNI_ROOT}/${abi}/libpython3_cli.so" ]] || return 1
    [[ -f "${JNI_ROOT}/${abi}/libpython3.so" ]] || return 1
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
for tool in git curl tar zip make cc patchelf python3; do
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
      ABI_EXTRA_CFLAGS=""
      ABI_EXTRA_LDFLAGS="-Wl,-z,max-page-size=16384"
      ABI_ELF_MACHINE="AArch64"
      ;;
    armeabi-v7a)
      ABI_TRIPLE="arm-linux-androideabi"
      ABI_CLANG="${TOOLCHAIN}/bin/armv7a-linux-androideabi${ANDROID_API}-clang"
      ABI_CXX="${TOOLCHAIN}/bin/armv7a-linux-androideabi${ANDROID_API}-clang++"
      ABI_TCC_CPU="arm"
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
# 1. TinyCC (mob branch) -> libtcc_cli.so + offline_c_runtime.tar.gz
# ------------------------------------------------------------------------------
build_tinycc() {
  echo "[offline-runtimes] === Building TinyCC (${TINYCC_BRANCH}) ==="
  local tcc_src="${WORK_DIR}/tinycc-src"
  local c_stage="${WORK_DIR}/offline_c_stage"
  mkdir -p "${c_stage}/include" "${c_stage}/lib"

  git clone --depth 1 --branch "${TINYCC_BRANCH}" "${TINYCC_REPO}" "${tcc_src}"

  # Copy TinyCC's own builtin compiler headers (stdarg.h, stddef.h, stdbool.h, float.h, tcclib.h...)
  if [[ -d "${tcc_src}/include" ]]; then
    cp -a "${tcc_src}/include/." "${c_stage}/include/"
  fi

  # Copy Android NDK Bionic standard C headers (common + arch-specific asm/ headers)
  # Exclude C++ STL and heavy Vulkan/OpenGL/media headers to keep the archive compact.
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
      ! -name "android" \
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

    (
      cd "${tcc_build}"
      "${tcc_src}/configure" \
        --cpu="${ABI_TCC_CPU}" \
        --triplet="${ABI_TRIPLE}" \
        --cc="${ABI_CLANG}" \
        --ar="${LLVM_AR}" \
        --strip="${LLVM_STRIP}" \
        --sysroot="${SYSROOT}" \
        --extra-cflags="-fPIE -O2 ${ABI_EXTRA_CFLAGS} -DTCC_ANDROID" \
        --extra-ldflags="-pie ${ABI_EXTRA_LDFLAGS} -lm -ldl" \
        --config-bcheck=no \
        --config-backtrace=no \
        --config-uClibc=no \
        --config-musl=no

      # Pre-build host c2str.exe and generate tccdefs_.h using the HOST C compiler so
      # TinyCC's Makefile never builds c2str.exe with the Android cross-compiler and
      # tries to execute an ARM binary on the x86_64 CI runner.
      "${HOST_CC}" -O2 -DC2STR "${tcc_src}/conftest.c" -o "${tcc_build}/c2str.exe"
      "${tcc_build}/c2str.exe" "${tcc_src}/include/tccdefs.h" "${tcc_build}/tccdefs_.h"
      touch -c "${tcc_build}/c2str.exe" "${tcc_build}/tccdefs_.h"

      # Build the tcc PIE executable itself (libtcc1.a is cross-compiled with Clang below)
      make -j"${JOBS}" tcc
    )

    cp -f "${tcc_build}/tcc" "${JNI_ROOT}/${abi}/libtcc_cli.so"
    "${LLVM_STRIP}" --strip-unneeded "${JNI_ROOT}/${abi}/libtcc_cli.so" || true
    chmod 0755 "${JNI_ROOT}/${abi}/libtcc_cli.so"
    verify_elf_binary "${JNI_ROOT}/${abi}/libtcc_cli.so" "${ABI_ELF_MACHINE}"

    # Cross-compile libtcc1.a with NDK Clang so we never attempt to execute target tcc on host
    local libtcc_obj_dir="${WORK_DIR}/libtcc1-obj-${abi}"
    mkdir -p "${libtcc_obj_dir}"
    local lib_objs=()
    local src_candidates=(
      "${tcc_src}/lib/libtcc1.c"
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
      if "${ABI_CLANG}" -O2 -fPIC ${ABI_EXTRA_CFLAGS} -I"${tcc_src}" -I"${tcc_src}/include" \
          -c "${src_file}" -o "${obj_file}" 2>/dev/null; then
        lib_objs+=("${obj_file}")
      fi
    done

    if [[ "${#lib_objs[@]}" -gt 0 ]]; then
      "${LLVM_AR}" rcs "${c_stage}/lib/${abi}/libtcc1.a" "${lib_objs[@]}"
    fi
  done

  # Provide a top-level libtcc1.a fallback alongside ABI-specific subdirs
  if [[ -f "${c_stage}/lib/arm64-v8a/libtcc1.a" ]]; then
    cp -f "${c_stage}/lib/arm64-v8a/libtcc1.a" "${c_stage}/lib/libtcc1.a"
  fi

  tar -czf "${ASSETS_ROOT}/offline_c_runtime.tar.gz" -C "${c_stage}" include lib
  echo "[offline-runtimes] Packed ${ASSETS_ROOT}/offline_c_runtime.tar.gz ($(du -h "${ASSETS_ROOT}/offline_c_runtime.tar.gz" | cut -f1))"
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
      CONFIG_SITE="${config_site}" \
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
      # directly into libpython3.so (zero dlopen() from filesDir on Android 10-16 W^X).
      python3 - "${py_build}/Modules/Setup.stdlib" "${py_build}/Modules/Setup.local" <<'PY'
import os, sys

stdlib_path, local_path = sys.argv[1], sys.argv[2]
allowlist = {
    "array", "_bisect", "_csv", "_datetime", "_heapq", "_json", "_opcode",
    "_pickle", "_queue", "_random", "_statistics", "_struct", "_typing",
    "binascii", "cmath", "fcntl", "math", "select", "unicodedata", "zlib",
    "_md5", "_sha1", "_sha2", "_sha3", "_blake2", "_socket", "mmap",
    "termios", "resource", "_posixsubprocess", "_contextvars",
}

static_lines = ["*static*"]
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
                    continue
            updated_stdlib.append(raw)
    with open(stdlib_path, "w", encoding="utf-8") as f:
        f.writelines(updated_stdlib)

with open(local_path, "w", encoding="utf-8") as f:
    f.write("\n".join(static_lines) + "\n")
print(f"[offline-runtimes] Promoted {len(static_lines) - 1} stdlib modules to static in Modules/Setup.local.")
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
ls -lh "${ASSETS_ROOT}/offline_c_runtime.tar.gz" "${ASSETS_ROOT}/offline_python_stdlib.zip"
