# Pinned whisper.cpp release: v1.7.4 (commit 1fe009c)
cmake_minimum_required(VERSION 3.22.1)
project(whisper_jni C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Optimization flags for ARM64 mobile performance (NEON, O3)
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O3 -DNDEBUG")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -O3 -DNDEBUG")
set(CMAKE_C_FLAGS_DEBUG "-O3 -DNDEBUG")
set(CMAKE_CXX_FLAGS_DEBUG "-O3 -DNDEBUG")
set(CMAKE_C_FLAGS_RELEASE "-O3 -DNDEBUG")
set(CMAKE_CXX_FLAGS_RELEASE "-O3 -DNDEBUG")

set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
# One library with only the code it uses, instead of six shared ones, and ggml's own threads instead of libomp.so
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
add_compile_options(-ffunction-sections -fdata-sections)

# The fast arm64 build uses ARMv8.2 dot-product and FP16 instructions, which CPUs before about 2018 (Cortex-A53,
# A57, A72, A73) do not have. The compat build leaves the architecture at the NDK default (ARMv8-a with NEON).
option(VOICE_COMPAT_CPU "arm64 build for every ARMv8-a CPU, without dot-product and FP16 instructions" OFF)
if (ANDROID_ABI STREQUAL "arm64-v8a" AND NOT VOICE_COMPAT_CPU)
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "ggml ARM arch" FORCE)
endif()

add_subdirectory(whisper.cpp)

add_library(whisper_jni SHARED whisper_jni.cpp)

target_include_directories(whisper_jni PRIVATE
    whisper.cpp/include
    whisper.cpp/ggml/include
)

target_link_libraries(whisper_jni
    whisper
    log
)
# max-page-size: devices with 16 KB memory pages cannot load a library aligned to 4 KB
target_link_options(whisper_jni PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)

# TinyASR (Rust, see tinyasr/VENDORED.md). rustup's cargo first: a distribution's Rust may be too old and has no Android targets
find_program(CARGO cargo HINTS $ENV{HOME}/.cargo/bin NO_CMAKE_FIND_ROOT_PATH REQUIRED)
set(TINYASR_RUSTFLAGS "")
if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(TINYASR_TARGET aarch64-linux-android)
elseif (ANDROID_ABI STREQUAL "armeabi-v7a")
    set(TINYASR_TARGET armv7-linux-androideabi)
    # its 32-bit ARM code is NEON assembly, which Rust does not turn on for this target
    set(TINYASR_RUSTFLAGS "-Ctarget-feature=+neon")
elseif (ANDROID_ABI STREQUAL "x86_64")
    set(TINYASR_TARGET x86_64-linux-android)
else()
    message(FATAL_ERROR "No TinyASR target for ${ANDROID_ABI}")
endif()
set(TINYASR_LIB ${CMAKE_CURRENT_BINARY_DIR}/tinyasr/${TINYASR_TARGET}/release/libtinyasr.a)
file(GLOB_RECURSE TINYASR_SOURCES CONFIGURE_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/tinyasr/src/*.rs)
add_custom_command(
    OUTPUT ${TINYASR_LIB}
    COMMAND ${CMAKE_COMMAND} -E env "RUSTFLAGS=${TINYASR_RUSTFLAGS}"
        ${CARGO} build --release --locked --features c-api --target ${TINYASR_TARGET}
        --manifest-path ${CMAKE_CURRENT_SOURCE_DIR}/tinyasr/Cargo.toml --target-dir ${CMAKE_CURRENT_BINARY_DIR}/tinyasr
    DEPENDS ${TINYASR_SOURCES} ${CMAKE_CURRENT_SOURCE_DIR}/tinyasr/Cargo.toml ${CMAKE_CURRENT_SOURCE_DIR}/tinyasr/Cargo.lock
    VERBATIM
)
add_custom_target(tinyasr_build DEPENDS ${TINYASR_LIB})
add_dependencies(whisper_jni tinyasr_build)
target_sources(whisper_jni PRIVATE tinyasr_jni.cpp)
target_include_directories(whisper_jni PRIVATE tinyasr/include)
target_link_libraries(whisper_jni ${TINYASR_LIB})
