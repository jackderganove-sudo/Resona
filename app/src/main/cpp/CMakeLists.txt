# Resona: whisper.cpp for AI sync (round 11 D1). Modelled on whisper.cpp's
# own Android example (examples/whisper.android/lib/src/main/jni/whisper).
cmake_minimum_required(VERSION 3.22.1)
project(resona_whisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(WHISPER_LIB_DIR ${CMAKE_SOURCE_DIR}/../../../../native/whisper.cpp)

# The decoder runs one small graph per token. Without OpenMP ggml starts a new
# set of threads for every graph; on a phone they begin cold on slow cores, and a
# token took 150-650 ms instead of 10 ms (Pixel, whisper base). whisper.cpp has
# one thread count for encoder and decoder, so its two decoding calls get their
# own (resona_decode_threads in whisper_jni.cpp); the encoder keeps all threads.
file(READ ${WHISPER_LIB_DIR}/src/whisper.cpp RESONA_WHISPER_SRC)
set(RESONA_DECODE_CALL "state->batch, params.n_threads, false, params.abort_callback")
string(FIND "${RESONA_WHISPER_SRC}" "${RESONA_DECODE_CALL}" RESONA_DECODE_CALL_AT)
if (RESONA_DECODE_CALL_AT EQUAL -1)
    message(FATAL_ERROR "whisper.cpp changed: decoding call not found, update the decoder thread patch")
endif ()
string(REPLACE "${RESONA_DECODE_CALL}"
    "state->batch, resona_decode_threads(params.n_threads), false, params.abort_callback"
    RESONA_WHISPER_SRC "${RESONA_WHISPER_SRC}")
file(WRITE ${CMAKE_BINARY_DIR}/resona_whisper_src.tmp "int resona_decode_threads(int n_threads);\n${RESONA_WHISPER_SRC}")
configure_file(${CMAKE_BINARY_DIR}/resona_whisper_src.tmp ${CMAKE_BINARY_DIR}/resona_whisper_src.cpp COPYONLY)

set(SOURCE_FILES
    ${CMAKE_BINARY_DIR}/resona_whisper_src.cpp
    ${CMAKE_SOURCE_DIR}/whisper_jni.cpp)
if (EXISTS ${WHISPER_LIB_DIR}/src/aneforge/whisper-aneforge.cpp)
    list(APPEND SOURCE_FILES ${WHISPER_LIB_DIR}/src/aneforge/whisper-aneforge.cpp)
endif ()

find_library(LOG_LIB log)
include(FetchContent)

add_library(resona_whisper SHARED ${SOURCE_FILES})
target_include_directories(resona_whisper PRIVATE ${WHISPER_LIB_DIR}/include ${WHISPER_LIB_DIR}/src)
target_compile_definitions(resona_whisper PUBLIC GGML_USE_CPU)
target_compile_definitions(resona_whisper PRIVATE WHISPER_VERSION="resona")

set(GGML_COMPILE_OPTIONS "")
if (${ANDROID_ABI} STREQUAL "arm64-v8a")
    target_compile_options(resona_whisper PRIVATE -march=armv8.2-a+fp16)
    set(GGML_COMPILE_OPTIONS -march=armv8.2-a+fp16)
elseif (${ANDROID_ABI} STREQUAL "armeabi-v7a")
    target_compile_options(resona_whisper PRIVATE -mfpu=neon-vfpv4)
    set(GGML_COMPILE_OPTIONS -mfpu=neon-vfpv4)
endif ()

target_compile_options(resona_whisper PRIVATE -O3 -fvisibility=hidden -fvisibility-inlines-hidden -ffunction-sections -fdata-sections)
target_link_options(resona_whisper PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)

set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
# The CPU code lives in ggml-cpu, which only follows this variable: without it
# it is built for plain armv8-a, without dot product and half-float instructions.
# WhisperNative checks that the device has them before loading the library.
if (${ANDROID_ABI} STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif ()
FetchContent_Declare(ggml SOURCE_DIR ${WHISPER_LIB_DIR}/ggml)
FetchContent_MakeAvailable(ggml)
target_compile_options(ggml PRIVATE ${GGML_COMPILE_OPTIONS})
if (TARGET ggml-cpu)
    target_compile_options(ggml-cpu PRIVATE -O3)
endif ()
target_link_libraries(resona_whisper ${LOG_LIB} android ggml)

# Resona: MP3 for the PS5 stick (320 kbit/s CBR) with LAME 3.100 (LGPL), its own library.
FetchContent_Declare(lame
    URL https://downloads.sourceforge.net/project/lame/lame/3.100/lame-3.100.tar.gz
    URL_HASH SHA256=ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e)
FetchContent_GetProperties(lame)
if (NOT lame_POPULATED)
    FetchContent_Populate(lame)
endif ()
file(GLOB RESONA_LAME_SOURCES ${lame_SOURCE_DIR}/libmp3lame/*.c)
list(FILTER RESONA_LAME_SOURCES EXCLUDE REGEX ".*mpglib_interface\\.c$")
add_library(resona_mp3 SHARED ${RESONA_LAME_SOURCES} ${CMAKE_SOURCE_DIR}/mp3_jni.cpp)
target_include_directories(resona_mp3 PRIVATE ${lame_SOURCE_DIR}/include ${lame_SOURCE_DIR}/libmp3lame)
target_compile_definitions(resona_mp3 PRIVATE STDC_HEADERS HAVE_STDINT_H ieee754_float32_t=float)
target_compile_options(resona_mp3 PRIVATE -O2 -w -fvisibility=hidden)
target_link_libraries(resona_mp3 ${LOG_LIB} m)

# ArchiveTune 16.1 (round 13): USB DAC bit-perfect output, as upstream builds it.
find_library(log-lib log)
FetchContent_Declare(libusb
    URL https://github.com/libusb/libusb/releases/download/v1.0.27/libusb-1.0.27.tar.bz2
    URL_HASH SHA256=ffaa41d741a8a3bee244ac8e54a72ea05bf2879663c098c82fc5757853441575)
FetchContent_MakeAvailable(libusb)

add_library(archivetune_libusb STATIC
    ${libusb_SOURCE_DIR}/libusb/core.c
    ${libusb_SOURCE_DIR}/libusb/descriptor.c
    ${libusb_SOURCE_DIR}/libusb/hotplug.c
    ${libusb_SOURCE_DIR}/libusb/io.c
    ${libusb_SOURCE_DIR}/libusb/sync.c
    ${libusb_SOURCE_DIR}/libusb/strerror.c
    ${libusb_SOURCE_DIR}/libusb/os/linux_usbfs.c
    ${libusb_SOURCE_DIR}/libusb/os/events_posix.c
    ${libusb_SOURCE_DIR}/libusb/os/threads_posix.c
    ${libusb_SOURCE_DIR}/libusb/os/linux_netlink.c)
target_include_directories(archivetune_libusb
    PRIVATE ${libusb_SOURCE_DIR}/android ${libusb_SOURCE_DIR}/libusb/os
    PUBLIC ${libusb_SOURCE_DIR}/libusb)
target_compile_options(archivetune_libusb PRIVATE -O2 -fvisibility=hidden -pthread -w)
set_target_properties(archivetune_libusb PROPERTIES POSITION_INDEPENDENT_CODE ON)

add_library(archivetune_usb SHARED bitperfect/usb_transport.cpp)
target_compile_options(archivetune_usb PRIVATE -O2 -Wall -Wextra -fvisibility=hidden)
target_link_libraries(archivetune_usb PRIVATE archivetune_libusb ${log-lib})
target_link_options(archivetune_usb PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,--gc-sections"
    "-Wl,--version-script,${CMAKE_CURRENT_SOURCE_DIR}/bitperfect/exports.map")
set_property(TARGET archivetune_usb APPEND PROPERTY LINK_DEPENDS
    "${CMAKE_CURRENT_SOURCE_DIR}/bitperfect/exports.map")

# Resona karaoke: vocal separation with ncnn (BSD-3-Clause), prebuilt static library.
FetchContent_Declare(ncnn_android
    URL https://github.com/Tencent/ncnn/releases/download/20261020/ncnn-20261020-android.zip
    URL_HASH SHA256=62a9edb493ceb42a5c9cbf2d3a79b3f44bff06c625134ffb64d183dcc42c25fc)
FetchContent_GetProperties(ncnn_android)
if (NOT ncnn_android_POPULATED)
    FetchContent_Populate(ncnn_android)
endif ()
add_library(resona_karaoke SHARED karaoke_jni.cpp)
target_include_directories(resona_karaoke PRIVATE ${ncnn_android_SOURCE_DIR}/${ANDROID_ABI}/include/ncnn)
target_compile_options(resona_karaoke PRIVATE -O2 -fopenmp -fno-rtti -fno-exceptions -fvisibility=hidden)
target_link_libraries(resona_karaoke PRIVATE ${ncnn_android_SOURCE_DIR}/${ANDROID_ABI}/lib/libncnn.a ${LOG_LIB} android jnigraphics)
target_link_options(resona_karaoke PRIVATE -fopenmp -static-openmp
    "-Wl,-z,max-page-size=16384" "-Wl,--gc-sections" "-Wl,--exclude-libs,ALL")
