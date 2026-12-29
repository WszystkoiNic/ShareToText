# SPDX-License-Identifier: GPL-3.0-or-later
# On Android this builds libocr.so. On a PC the same sources become ocr_cli, used to measure accuracy.
cmake_minimum_required(VERSION 3.22)
project(ocr CXX C)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(NCNN_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/ncnn)
if(NOT EXISTS ${NCNN_DIR}/src/net.h)
    message(FATAL_ERROR "ncnn is missing, run: git submodule update --init")
endif()

# Only the layers our two models use, which cuts the library to about a third.
set(LAYERS Input Convolution ConvolutionDepthWise BinaryOp Split InnerProduct HardSigmoid GELU Pooling Reshape Interp
    Reduction Deconvolution Concat Sigmoid Padding LayerNorm Gemm Swish Permute MultiHeadAttention Squeeze Softmax
    # Not in the .param files, but created internally by the layers above or by ncnn::Mat helpers.
    ReLU Flatten Packing Cast Quantize Dequantize Requantize)
file(STRINGS ${NCNN_DIR}/src/CMakeLists.txt ALL_LAYERS REGEX "^ncnn_add_layer\\(")
foreach(l IN LISTS ALL_LAYERS)
    string(REGEX REPLACE "^ncnn_add_layer\\(([A-Za-z0-9_]+).*" "\\1" name "${l}")
    list(FIND LAYERS ${name} found)
    string(TOLOWER ${name} lower)
    if(found EQUAL -1)
        set(WITH_LAYER_${lower} OFF CACHE BOOL "" FORCE)
    else()
        set(WITH_LAYER_${lower} ON CACHE BOOL "" FORCE)
        list(REMOVE_ITEM LAYERS ${name})
    endif()
endforeach()
if(LAYERS)
    message(FATAL_ERROR "layers unknown to this ncnn version: ${LAYERS}")
endif()

# DISABLE_EXCEPTION is off so that running out of memory inside ncnn can be reported instead of ending the process.
foreach(o PLATFORM_API VULKAN WEIGHT_QUANT BF16 C_API PIXEL PIXEL_ROTATE PIXEL_AFFINE PIXEL_DRAWING DISABLE_EXCEPTION
        BUILD_TOOLS BUILD_EXAMPLES BUILD_BENCHMARK BUILD_TESTS INSTALL_SDK)
    set(NCNN_${o} OFF CACHE BOOL "" FORCE)
endforeach()
# For the layers that tools/models/build.sh turns into 8-bit integers.
set(NCNN_INT8 ON CACHE BOOL "" FORCE)
# The OpenMP runtime of the NDK, not the small one inside ncnn: that one wakes the threads one after another for every layer,
# which makes finding the text up to a fifth slower on a phone.
set(NCNN_SIMPLEOMP OFF CACHE BOOL "" FORCE)

if(ANDROID)
    # The library has to come out the same on every computer, so that F-Droid can check that a release was built from this
    # source. The NDK turns debug info on, and with OpenMP that leaves the full path of every source file in the result.
    add_compile_options(-g0)
    add_link_options(LINKER:--build-id=none)
endif()
if(NOT CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64")
    # x86 is only for testing, so skip the variants for newer CPUs, which take very long to compile.
    foreach(o AVX512 AVXVNNI AVXVNNIINT8 AVXVNNIINT16 AVXNECONVERT)
        set(NCNN_${o} OFF CACHE BOOL "" FORCE)
    endforeach()
endif()
add_subdirectory(${NCNN_DIR} ncnn EXCLUDE_FROM_ALL)
target_compile_options(ncnn PRIVATE -Wno-unused-variable -Wno-unused-parameter)

set(SOURCES ocr.cpp geometry.cpp)
if(ANDROID)
    add_library(ocr SHARED ${SOURCES} jni.cpp)
    target_link_libraries(ocr ncnn android jnigraphics log)
    target_link_options(ocr PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
    set(TARGET ocr)
else()
    add_executable(ocr_cli ${SOURCES} ocr_cli.cpp)
    target_link_libraries(ocr_cli ncnn pthread)
    set(TARGET ocr_cli)
    # Used by tools/models/build.sh.
    add_executable(ncnn2int8 EXCLUDE_FROM_ALL ${NCNN_DIR}/tools/quantize/ncnn2int8.cpp)
    target_link_libraries(ncnn2int8 ncnn)
    add_executable(geometry_test geometry.cpp geometry_test.cpp)
    enable_testing()
    add_test(NAME geometry COMMAND geometry_test)
endif()
target_compile_options(${TARGET} PRIVATE -Wall -Wextra -fvisibility=hidden -ffunction-sections -fdata-sections)
