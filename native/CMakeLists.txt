cmake_minimum_required(VERSION 3.20)
project(opus4j LANGUAGES C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

if(MSVC)
    set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
    set(OPUS_STATIC_RUNTIME ON CACHE BOOL "" FORCE)
endif()

include(FetchContent)

set(OPUS_BUILD_SHARED_LIBRARY OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
set(OPUS_DRED OFF CACHE BOOL "" FORCE)
set(OPUS_OSCE OFF CACHE BOOL "" FORCE)
set(OPUS_DEEP_PLC OFF CACHE BOOL "" FORCE)
set(OPUS_ENABLE_FLOAT_API ON CACHE BOOL "" FORCE)
set(OPUS_INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
set(OPUS_INSTALL_CMAKE_CONFIG_MODULE OFF CACHE BOOL "" FORCE)

# On Windows ARM64, OpusConfig.cmake only checks lowercase "aarch64" and misses "ARM64",
# leaving OPUS_MAY_HAVE_NEON=ON so armcpu.c executes 32-bit ARMv7 __emit opcodes inside
# __try/__except — which HotSpot's Vectored Exception Handler intercepts and aborts on.
# NEON is mandatory on AArch64, so force-presume NEON and disable runtime __emit probing.
if(WIN32 AND (CMAKE_SYSTEM_PROCESSOR MATCHES "(ARM64|aarch64)" OR CMAKE_GENERATOR_PLATFORM MATCHES "(ARM64|arm64)"))
    set(OPUS_MAY_HAVE_NEON OFF CACHE BOOL "" FORCE)
    set(OPUS_PRESUME_NEON ON CACHE BOOL "" FORCE)
endif()

FetchContent_Declare(
    opus
    GIT_REPOSITORY https://github.com/xiph/opus.git
    GIT_TAG v1.6.1
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(opus)

# Locate JNI headers without linking against jvm.lib/libjvm.so
find_package(JNI)
if(NOT JNI_INCLUDE_DIRS)
    if(DEFINED ENV{JAVA_HOME})
        file(TO_CMAKE_PATH "$ENV{JAVA_HOME}" JAVA_HOME_CMAKE)
        set(JNI_INCLUDE_DIRS "${JAVA_HOME_CMAKE}/include")
        if(WIN32)
            list(APPEND JNI_INCLUDE_DIRS "${JAVA_HOME_CMAKE}/include/win32")
        elseif(APPLE)
            list(APPEND JNI_INCLUDE_DIRS "${JAVA_HOME_CMAKE}/include/darwin")
        else()
            list(APPEND JNI_INCLUDE_DIRS "${JAVA_HOME_CMAKE}/include/linux")
        endif()
    else()
        message(FATAL_ERROR "JNI headers not found. Set JAVA_HOME or install a JDK.")
    endif()
endif()

set(OPUS4J_SOURCES src/opus4j_jni.c)
if(WIN32)
    list(APPEND OPUS4J_SOURCES src/opus4j.def)
endif()

add_library(opus4j SHARED ${OPUS4J_SOURCES})

set_target_properties(opus4j PROPERTIES
    OUTPUT_NAME "opus4j"
    C_VISIBILITY_PRESET hidden
)

if(WIN32)
    set_target_properties(opus4j PROPERTIES PREFIX "")
endif()

target_include_directories(opus4j PRIVATE
    ${JNI_INCLUDE_DIRS}
    ${opus_SOURCE_DIR}/include
)

target_link_libraries(opus4j PRIVATE opus)

if(MSVC)
    target_compile_options(opus4j PRIVATE /W3 $<$<CONFIG:Release>:/O2>)
    target_link_options(opus4j PRIVATE $<$<CONFIG:Release>:/OPT:REF /OPT:ICF>)
elseif(MINGW)
    target_compile_options(opus4j PRIVATE -Wall -Wextra -Wno-unused-parameter $<$<CONFIG:Release>:-O3>)
    target_link_options(opus4j PRIVATE -static -static-libgcc $<$<CONFIG:Release>:-s>)
elseif(APPLE)
    target_compile_options(opus4j PRIVATE -Wall -Wextra -Wno-unused-parameter $<$<CONFIG:Release>:-O3>)
    set_target_properties(opus4j PROPERTIES LINK_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/src/opus4j.exp")
    target_link_options(opus4j PRIVATE
        "-Wl,-exported_symbols_list,${CMAKE_CURRENT_SOURCE_DIR}/src/opus4j.exp"
        -Wl,-u,_opus_encoder_create
        -Wl,-u,_opus_encode
        -Wl,-u,_opus_encode_float
        -Wl,-u,_opus_encoder_destroy
        -Wl,-u,_opus_encoder_ctl
        -Wl,-u,_opus_decoder_create
        -Wl,-u,_opus_decode
        -Wl,-u,_opus_decode_float
        -Wl,-u,_opus_decoder_destroy
        -Wl,-u,_opus_decoder_ctl
        -Wl,-u,_opus_get_version_string
        -Wl,-u,_opus_strerror
        $<$<CONFIG:Release>:-Wl,-dead_strip>
    )
else()
    target_compile_options(opus4j PRIVATE -Wall -Wextra -Wno-unused-parameter $<$<CONFIG:Release>:-O3>)
    set_target_properties(opus4j PROPERTIES LINK_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/src/opus4j.map")
    target_link_options(opus4j PRIVATE
        "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/src/opus4j.map"
        -Wl,-u,opus_encoder_create
        -Wl,-u,opus_encode
        -Wl,-u,opus_encode_float
        -Wl,-u,opus_encoder_destroy
        -Wl,-u,opus_encoder_ctl
        -Wl,-u,opus_decoder_create
        -Wl,-u,opus_decode
        -Wl,-u,opus_decode_float
        -Wl,-u,opus_decoder_destroy
        -Wl,-u,opus_decoder_ctl
        -Wl,-u,opus_get_version_string
        -Wl,-u,opus_strerror
        $<$<CONFIG:Release>:-Wl,-s>
    )
endif()
