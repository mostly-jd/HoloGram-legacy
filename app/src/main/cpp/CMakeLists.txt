cmake_minimum_required(VERSION 3.16)
project(hologram_native C CXX)

set(HOLO_TDLIB_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../libs" CACHE PATH "ABI directories containing libtdjson.so")
set(tdjson_path "${HOLO_TDLIB_DIR}/${ANDROID_ABI}/libtdjson.so")
if(NOT EXISTS "${tdjson_path}")
    message(FATAL_ERROR "Missing ${tdjson_path}. Run build.sh --native-only or supply the pinned TDLib library for ${ANDROID_ABI}.")
endif()

add_compile_options(-ffunction-sections -fdata-sections "$<$<CONFIG:Release>:-O2>")
if(ANDROID_ABI STREQUAL "armeabi-v7a")
    add_compile_options(-march=armv7-a -mfpu=neon -mfloat-abi=softfp)
elseif(ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "x86_64")
    add_link_options("-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
endif()

find_library(log-lib log)
find_library(graphics-lib jnigraphics)

include(FetchContent)
set(BUILD_SHARED_LIBS OFF)
set(LOTTIE_MODULE OFF CACHE BOOL "No external image loaders" FORCE)
set(LOTTIE_THREAD OFF CACHE BOOL "Animation is scheduled by HoloGram" FORCE)
set(LOTTIE_CACHE OFF CACHE BOOL "No global animation cache" FORCE)
set(OPUS_FIXED_POINT ON CACHE BOOL "Low-cost ARM voice encoding" FORCE)
# Opus 1.5.2's fixed-point CMake build selects incomplete SIMD source sets on Android.
set(OPUS_DISABLE_INTRINSICS ON CACHE BOOL "Use the portable Opus path on Android" FORCE)
FetchContent_Declare(rlottie
    URL https://codeload.github.com/Samsung/rlottie/tar.gz/ea06d2f29ba01b8d06c00a838d107f5e484ae59b
    URL_HASH SHA256=a89e071a3455ccbf8f61af67aad0657259ae9aabdf3afe3a0670954370cdd37a)
FetchContent_Declare(opus
    URL https://downloads.xiph.org/releases/opus/opus-1.5.2.tar.gz
    URL_HASH SHA256=65c1d2f78b9f2fb20082c38cbe47c951ad5839345876e46941612ee87f9a7ce1)
FetchContent_MakeAvailable(rlottie opus)
# A standalone rlottie version script would hide the application's JNI entry points.
get_target_property(lottie-link-interface rlottie INTERFACE_LINK_LIBRARIES)
list(FILTER lottie-link-interface EXCLUDE REGEX "version-script")
set_property(TARGET rlottie PROPERTY INTERFACE_LINK_LIBRARIES "${lottie-link-interface}")
# The pinned rlottie Pixman assembly requires GNU assembler macros that r21e's
# integrated assembler does not support. Keep its portable raster path.
get_target_property(lottie-sources rlottie SOURCES)
list(FILTER lottie-sources EXCLUDE REGEX "pixman-arm-neon.*\\.S$")
set_property(TARGET rlottie PROPERTY SOURCES "${lottie-sources}")
target_compile_options(rlottie PRIVATE -U__ARM_NEON__)
set_target_properties(rlottie opus PROPERTIES POSITION_INDEPENDENT_CODE ON)

# Keep prebuilt TDLib outside jniLibs; Gradle packages the imported dependency.
add_library(tdjson SHARED IMPORTED)
set_target_properties(tdjson PROPERTIES IMPORTED_LOCATION "${tdjson_path}")

# JNI bridge to TDLib + Exteria C authentication state machine
add_library(tdjni SHARED
    tdjni.cpp
    exteria_auth.c
    exteria_runtime.c
    exteria_jni.cpp
    media_jni.cpp
)
target_include_directories(tdjni PRIVATE ${CMAKE_SOURCE_DIR})
target_compile_options(tdjni PRIVATE "$<$<COMPILE_LANGUAGE:CXX>:-fno-exceptions;-fno-rtti>")
target_link_libraries(tdjni tdjson rlottie opus ${log-lib} ${graphics-lib})
target_link_options(tdjni PRIVATE "-Wl,--gc-sections")

# WARP / WireGuard: lwIP gives the local SOCKS relay an IP stack that can only reach its tunnel.
FetchContent_Declare(holo_lwip
    URL https://codeload.github.com/lwip-tcpip/lwip/tar.gz/07a0dec3d4fa08ec332e5c297c40899ae6c727c6
    URL_HASH SHA256=995ad823bfd14716b4518002eca4c5540cfaaf99b56da9c38ccad3114fb49081)
FetchContent_Declare(holo_wireguard
    URL https://codeload.github.com/smartalock/wireguard-lwip/tar.gz/cfba91666590e86bd67842c71cedf9a423be823a
    URL_HASH SHA256=cb44505fecf411390b09f2f8058244fa73442b6f57ec39c2cea3358e7c94c4ba)
FetchContent_Populate(holo_lwip)
FetchContent_Populate(holo_wireguard)
file(GLOB warp_ip_sources
    "${holo_lwip_SOURCE_DIR}/src/core/*.c"
    "${holo_lwip_SOURCE_DIR}/src/core/ipv4/*.c"
    "${holo_lwip_SOURCE_DIR}/src/api/*.c")
file(GLOB warp_crypto_sources "${holo_wireguard_SOURCE_DIR}/src/crypto/refc/*.c")
add_library(warp_jni SHARED warp_relay.c warpip/warp_stack.c warpip/posix_arch.c
    ${warp_ip_sources} ${warp_crypto_sources}
    "${holo_wireguard_SOURCE_DIR}/src/crypto.c" "${holo_wireguard_SOURCE_DIR}/src/wireguard.c")
target_include_directories(warp_jni PRIVATE warpip "${holo_lwip_SOURCE_DIR}/src/include"
    "${holo_wireguard_SOURCE_DIR}/src")
target_link_libraries(warp_jni ${log-lib})
target_link_options(warp_jni PRIVATE "-Wl,--gc-sections")
