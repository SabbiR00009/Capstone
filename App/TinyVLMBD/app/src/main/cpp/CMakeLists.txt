# TinyVLM BD — native llama.cpp + mtmd (vision) engine for Android.
#
# llama.cpp is NOT vendored in this repo. Put it here once (see README_APP.md):
#   cd app/src/main/cpp
#   git clone https://github.com/ggml-org/llama.cpp
#   cd llama.cpp && git checkout 1094646c1fb706b0bc7cf3569c707a173032a01d
# Use the SAME commit as Notebook 09 (the GGUF files were made and tested with it).

cmake_minimum_required(VERSION 3.22.1)
project(tinyvlm_jni C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)  # static llama/mtmd libs go into one shared .so

set(LLAMA_DIR ${CMAKE_CURRENT_LIST_DIR}/llama.cpp)
if (NOT EXISTS ${LLAMA_DIR}/CMakeLists.txt)
    message(FATAL_ERROR
        "llama.cpp not found at ${LLAMA_DIR}. Clone it there at commit "
        "1094646c1fb706b0bc7cf3569c707a173032a01d (see README_APP.md).")
endif()

# Library-only build: llama + ggml + mtmd. No tools, server, tests, curl.
set(LLAMA_BUILD_COMMON   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP      OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD     ON  CACHE BOOL "" FORCE)  # standalone libmtmd for bindings
set(MTMD_VIDEO           OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS    OFF CACHE BOOL "" FORCE)  # one .so for the app

if (ANDROID_ABI STREQUAL "arm64-v8a")
    # Same choices as llama.cpp's own examples/llama.android.
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)  # fast Q4_0 / Q8 kernels on ARM
    set(GGML_OPENMP       ON CACHE BOOL "" FORCE)
    set(GGML_NATIVE       OFF CACHE BOOL "" FORCE)
    # Without this the CPU code is built for plain ARMv8.0 (no dot-product, no fp16 math) and runs
    # several times slower. ARMv8.2 + dotprod + fp16 is supported by every arm64 phone with 6 GB+ RAM
    # (Cortex-A55/A75 and newer, 2018+). KleidiAI still picks i8mm/SME kernels at runtime when present.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif()

add_subdirectory(${LLAMA_DIR} build-llama)

add_library(tinyvlm_jni SHARED tinyvlm_jni.cpp)
target_include_directories(tinyvlm_jni PRIVATE
    ${LLAMA_DIR}/include
    ${LLAMA_DIR}/ggml/include
    ${LLAMA_DIR}/tools/mtmd)
target_link_libraries(tinyvlm_jni PRIVATE mtmd llama ggml)
if (ANDROID)
    target_link_libraries(tinyvlm_jni PRIVATE android log)
endif()
