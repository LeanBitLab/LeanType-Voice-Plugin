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

# The CPU backend is built in variants for different CPU generations (arm64: ARMv8.0 up to ARMv9.2 with i8mm
# and SME, x86_64 likewise) and ggml loads the best one for the phone at runtime, as the LeanType offline AI
# plugin does. So the arm64 build runs on every ARMv8-a CPU and uses what newer ones can.
# VOICE_COMPAT_CPU is not needed any more and changes nothing.
option(VOICE_COMPAT_CPU "no effect: the CPU backend variants cover every ARMv8-a CPU" OFF)
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
if (ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "x86_64")
    set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
endif()
if (ANDROID_ABI STREQUAL "arm64-v8a")
    # fast kernels for quantized models on ARM (i8mm, SME), chosen at runtime
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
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
    ggml
    log
)
