# Host-JVM native build (Mode B: desktop CPU-only, zero HTTP).
# Builds hopa_mmbert_packed(.dll/.so) + hopa_vlm(.dll/.so).
cmake_minimum_required(VERSION 3.22.1)
project(hopa_host_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

if(NOT DEFINED ENV{JAVA_HOME} AND EXISTS "C:/Program Files/Microsoft/jdk-17.0.21.102-hotspot")
    set(ENV{JAVA_HOME} "C:/Program Files/Microsoft/jdk-17.0.21.102-hotspot")
endif()
find_package(JNI REQUIRED)

# CPU-only native flags matching scorer_server/CMakeLists.txt (b12534).
set(GGML_NATIVE ON CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE ON CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

if(NOT DEFINED LLAMA_SRC_DIR OR NOT EXISTS "${LLAMA_SRC_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "Pass -DLLAMA_SRC_DIR=<path to llama.cpp b12534>")
endif()

get_filename_component(_cpp_dir "${CMAKE_CURRENT_SOURCE_DIR}/.." ABSOLUTE)

# Apply DROIDFLOW_MMBERT_PACKED patch idempotently before building llama.
execute_process(
    COMMAND "${CMAKE_COMMAND}" -DLLAMA_SRC_DIR=${LLAMA_SRC_DIR} -P "${_cpp_dir}/patches/apply_mmbert_packed.cmake"
    RESULT_VARIABLE _patch_rc
)
if(NOT _patch_rc EQUAL 0)
    message(FATAL_ERROR "apply_mmbert_packed.cmake failed with code ${_patch_rc}")
endif()

add_subdirectory("${LLAMA_SRC_DIR}" llama_build)

# Pull in mtmd for in-process multimodal VLM (zero HTTP).
if(EXISTS "${LLAMA_SRC_DIR}/tools/mtmd/CMakeLists.txt")
    set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
    add_subdirectory("${LLAMA_SRC_DIR}/tools/mtmd" mtmd_build)
endif()

add_library(hopa_mmbert_packed SHARED "${_cpp_dir}/src/hopa_mmbert_packed.cpp")
target_include_directories(hopa_mmbert_packed PRIVATE
    ${JNI_INCLUDE_DIRS}
    "${LLAMA_SRC_DIR}/include"
    "${LLAMA_SRC_DIR}/ggml/include"
)
target_link_libraries(hopa_mmbert_packed PRIVATE llama)
target_compile_options(hopa_mmbert_packed PRIVATE -O2)
set_target_properties(hopa_mmbert_packed PROPERTIES PREFIX "")
if(MINGW)
    target_link_options(hopa_mmbert_packed PRIVATE -static-libgcc -static-libstdc++ -Wl,-Bstatic -lwinpthread -Wl,-Bdynamic)
endif()

add_library(hopa_vlm SHARED "${_cpp_dir}/src/hopa_vlm.cpp")
target_include_directories(hopa_vlm PRIVATE
    ${JNI_INCLUDE_DIRS}
    "${LLAMA_SRC_DIR}/include"
    "${LLAMA_SRC_DIR}/ggml/include"
    "${LLAMA_SRC_DIR}/tools/mtmd"
)
target_link_libraries(hopa_vlm PRIVATE llama)
if(TARGET mtmd)
    target_link_libraries(hopa_vlm PRIVATE mtmd)
    target_compile_definitions(hopa_vlm PRIVATE HOPA_HAS_MTMD=1)
    message(STATUS "hopa_vlm: HOPA_HAS_MTMD=1 enabled")
else()
    message(WARNING "hopa_vlm: mtmd target not found; building text-only")
endif()
target_compile_options(hopa_vlm PRIVATE -O2)
set_target_properties(hopa_vlm PROPERTIES PREFIX "")
if(MINGW)
    target_link_options(hopa_vlm PRIVATE -static-libgcc -static-libstdc++ -Wl,-Bstatic -lwinpthread -Wl,-Bdynamic)
endif()
