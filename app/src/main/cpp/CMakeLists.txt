cmake_minimum_required(VERSION 3.22.1)
project(breeze_usbdac LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(
    breeze_usbdac
    SHARED
    usbdac/uac_descriptor_parser.cpp
    usbdac/usb_iso_engine.cpp
    usbdac/usbdac_jni.cpp
)

target_include_directories(
    breeze_usbdac
    PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/usbdac
)

target_compile_options(
    breeze_usbdac
    PRIVATE
    -Wall
    -Wextra
    -Werror=return-type
    -fno-exceptions
    -fno-rtti
    -fno-math-errno
    -fvisibility=hidden
    -fvisibility-inlines-hidden
    -ffunction-sections
    -fdata-sections
)

# Android 15/16/17 16KB ELF page alignment + dead-code & hidden-lib symbol stripping
target_link_options(
    breeze_usbdac
    PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
)

find_library(log-lib log)
target_link_libraries(
    breeze_usbdac
    PRIVATE
    ${log-lib}
)
