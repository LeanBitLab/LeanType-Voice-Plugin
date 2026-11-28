# Pinned whisper.cpp release: v1.9.6 (commit 96ec4d9), with the patches in patches/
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
set(WHISPER_NO_OPENMP ON CACHE BOOL "" FORCE)
# ggml's own thread pool (see the patch below), not OpenMP
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

# The fast arm64 build uses ARMv8.2 dot-product and FP16 instructions, which CPUs before about 2018 (Cortex-A53,
# A57, A72, A73) do not have. The compat build leaves the architecture at the NDK default (ARMv8-a with NEON).
option(VOICE_COMPAT_CPU "arm64 build for every ARMv8-a CPU, without dot-product and FP16 instructions" OFF)
if (ANDROID_ABI STREQUAL "arm64-v8a" AND NOT VOICE_COMPAT_CPU)
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "ggml ARM arch" FORCE)
endif()

# LeanType patch: one thread pool for the CPU backend on the fastest cores, instead of new threads for
# every graph (every decoded token). Applied to the submodule's working tree once.
set(WHISPER_PATCH ${CMAKE_CURRENT_SOURCE_DIR}/patches/whisper-threadpool.patch)
execute_process(COMMAND git apply --reverse --check ${WHISPER_PATCH}
    WORKING_DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR}/whisper.cpp RESULT_VARIABLE WHISPER_PATCH_PRESENT OUTPUT_QUIET ERROR_QUIET)
if (NOT WHISPER_PATCH_PRESENT EQUAL 0)
    execute_process(COMMAND git apply ${WHISPER_PATCH}
        WORKING_DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR}/whisper.cpp RESULT_VARIABLE WHISPER_PATCH_RESULT)
    if (NOT WHISPER_PATCH_RESULT EQUAL 0)
        message(FATAL_ERROR "whisper.cpp patch ${WHISPER_PATCH} does not apply")
    endif()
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
