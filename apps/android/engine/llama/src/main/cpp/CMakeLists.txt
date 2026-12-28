cmake_minimum_required(VERSION 3.22.1)
project(hopa_llama CXX C)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Pin the exact same llama.cpp tag as the host build (b12534) so host and
# Android logits and mtmd APIs stay strictly aligned.
include(FetchContent)

# Always optimize ggml/llama/mtmd kernels even in Android Debug APKs:
# -O0 scalar tensor loops run 30-100x slower and stall VLM prefill.
set(CMAKE_C_FLAGS_DEBUG "-O3 -DNDEBUG" CACHE STRING "" FORCE)
set(CMAKE_CXX_FLAGS_DEBUG "-O3 -DNDEBUG" CACHE STRING "" FORCE)
if(ANDROID_ABI STREQUAL "x86_64")
    set(GGML_SSE42 ON CACHE BOOL "" FORCE)
    if(HOPA_X86_AVX2)
        set(GGML_AVX ON CACHE BOOL "" FORCE)
        set(GGML_AVX2 ON CACHE BOOL "" FORCE)
        set(GGML_FMA ON CACHE BOOL "" FORCE)
        set(GGML_F16C ON CACHE BOOL "" FORCE)
        message(STATUS "hopa_llama: enabling AVX/AVX2/FMA/F16C for x86_64")
    endif()
endif()

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

if(DEFINED LLAMA_SRC_DIR AND EXISTS "${LLAMA_SRC_DIR}/CMakeLists.txt")
    set(_llama_src "${LLAMA_SRC_DIR}")
    message(STATUS "hopa_llama: using local llama.cpp at ${_llama_src}")
else()
    FetchContent_Declare(
        llama
        URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/b12534.tar.gz
    )
    FetchContent_GetProperties(llama)
    if(NOT llama_POPULATED)
        FetchContent_Populate(llama)
    endif()
    set(_llama_src "${llama_SOURCE_DIR}")
endif()

# Fail-closed: apply DROIDFLOW_MMBERT_PACKED shared-prefix asymmetric attention
# BEFORE compiling llama. Vanilla llama.cpp silently mis-masks candidates 1..k-1.
execute_process(
    COMMAND "${CMAKE_COMMAND}" -DLLAMA_SRC_DIR=${_llama_src} -P "${CMAKE_CURRENT_SOURCE_DIR}/patches/apply_mmbert_packed.cmake"
    RESULT_VARIABLE _patch_rc
)
if(NOT _patch_rc EQUAL 0)
    message(FATAL_ERROR "apply_mmbert_packed.cmake failed with code ${_patch_rc}")
endif()

if(DEFINED LLAMA_SRC_DIR AND EXISTS "${LLAMA_SRC_DIR}/CMakeLists.txt")
    add_subdirectory("${_llama_src}" llama_build)
else()
    add_subdirectory("${_llama_src}" "${llama_BINARY_DIR}")
endif()

# Build mtmd for in-process multimodal VLM (zero HTTP) on Android too.
if(EXISTS "${_llama_src}/tools/mtmd/CMakeLists.txt")
    set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
    add_subdirectory("${_llama_src}/tools/mtmd" mtmd_build)
endif()

add_library(hopa_llama SHARED src/hopa_llama.cpp)
target_include_directories(hopa_llama PRIVATE "${_llama_src}/include" "${_llama_src}/ggml/include")
target_link_libraries(hopa_llama PRIVATE llama)
target_compile_options(hopa_llama PRIVATE -O2 -fvisibility=hidden)

# Packed prefix-shared attention mmBERT ranker (GGUF, CPU-only, zero HTTP/IPC).
add_library(hopa_mmbert_packed SHARED src/hopa_mmbert_packed.cpp)
target_include_directories(hopa_mmbert_packed PRIVATE "${_llama_src}/include" "${_llama_src}/ggml/include")
target_link_libraries(hopa_mmbert_packed PRIVATE llama)
target_compile_options(hopa_mmbert_packed PRIVATE -O2 -fvisibility=hidden)

# In-process CPU-only VLM (GGUF + mtmd/mmproj, zero HTTP).
add_library(hopa_vlm SHARED src/hopa_vlm.cpp)
target_include_directories(hopa_vlm PRIVATE
    "${_llama_src}/include"
    "${_llama_src}/ggml/include"
    "${_llama_src}/tools/mtmd"
)
target_link_libraries(hopa_vlm PRIVATE llama)
if(NOT TARGET mtmd)
    message(FATAL_ERROR "hopa_vlm requires the mtmd target for multimodal vision support on Android")
endif()
target_link_libraries(hopa_vlm PRIVATE mtmd)
if(ANDROID)
    target_link_libraries(hopa_vlm PRIVATE log)
endif()
target_compile_definitions(hopa_vlm PRIVATE HOPA_HAS_MTMD=1)
target_compile_options(hopa_vlm PRIVATE -O2 -fvisibility=hidden)
