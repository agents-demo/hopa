cmake_minimum_required(VERSION 3.22.1)
project(hopa_llama CXX C)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# llama.cpp is fetched at a pinned tag instead of being vendored: the tree is
# large, and a tag is a smaller promise to keep than a copy of the sources.
include(FetchContent)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

FetchContent_Declare(
    llama
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG v1.0.0
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(llama)

add_library(hopa_llama SHARED src/hopa_llama.cpp)
target_link_libraries(hopa_llama PRIVATE llama)
target_compile_options(hopa_llama PRIVATE -O2 -fvisibility=hidden)

# Packed prefix-shared attention mmBERT ranker (GGUF, CPU-only, zero HTTP/IPC).
add_library(hopa_mmbert_packed SHARED src/hopa_mmbert_packed.cpp)
target_link_libraries(hopa_mmbert_packed PRIVATE llama)
target_compile_options(hopa_mmbert_packed PRIVATE -O2 -fvisibility=hidden)

# In-process CPU-only VLM (GGUF + mtmd/mmproj, zero HTTP).
add_library(hopa_vlm SHARED src/hopa_vlm.cpp)
target_link_libraries(hopa_vlm PRIVATE llama)
if(TARGET mtmd)
    target_link_libraries(hopa_vlm PRIVATE mtmd)
    target_compile_definitions(hopa_vlm PRIVATE HOPA_HAS_MTMD=1)
endif()
target_compile_options(hopa_vlm PRIVATE -O2 -fvisibility=hidden)
