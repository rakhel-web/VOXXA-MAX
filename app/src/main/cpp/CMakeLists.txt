cmake_minimum_required(VERSION 3.22.1)
project(voxxa_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# 1. Standalone PIE executable for evdev/uinput touch scaling
add_executable(voxxa_engine voxxa_touch_engine.cpp)
set_target_properties(voxxa_engine PROPERTIES
    PREFIX "lib"
    OUTPUT_NAME "voxxa_engine"
    SUFFIX ".so"
)
target_compile_options(voxxa_engine PRIVATE -O2 -fPIE -fvisibility=hidden -Wall -Wextra)
target_link_options(voxxa_engine PRIVATE -pie -Wl,--strip-all)

# 2. Native JNI anti-tamper & device-binding library
add_library(voxxa_guard SHARED voxxa_guard.cpp)
if(DEFINED VOXXA_EXPECTED_CERT_SHA256 AND NOT VOXXA_EXPECTED_CERT_SHA256 STREQUAL "")
    target_compile_definitions(voxxa_guard PRIVATE VOXXA_EXPECTED_CERT_SHA256="${VOXXA_EXPECTED_CERT_SHA256}")
endif()
target_compile_options(voxxa_guard PRIVATE -O2 -fvisibility=hidden -Wall -Wextra)
target_link_options(voxxa_guard PRIVATE -Wl,--strip-all)
target_link_libraries(voxxa_guard log)
