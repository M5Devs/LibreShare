cmake_minimum_required(VERSION 3.22)
project(shara_jni LANGUAGES CXX)

set(SHARA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
add_subdirectory(
    ${CMAKE_CURRENT_SOURCE_DIR}/../../../../shara-core
    shara-core
)

add_library(shara_jni SHARED shara_jni.cpp)
target_link_libraries(shara_jni PRIVATE shara_core)
target_compile_features(shara_jni PRIVATE cxx_std_17)
set_target_properties(shara_jni PROPERTIES CXX_STANDARD 17 CXX_STANDARD_REQUIRED ON)
