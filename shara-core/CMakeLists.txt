cmake_minimum_required(VERSION 3.22)
project(shara_core LANGUAGES C CXX)

option(SHARA_BUILD_TESTS "Build shara-core unit tests" ON)

add_library(shara_core STATIC
    src/shara_core.cpp
    src/crc32.cpp
    src/sha256.cpp
    src/scheduler.cpp
)

target_include_directories(shara_core
    PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include
    PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/src
)
target_compile_features(shara_core PUBLIC cxx_std_17)
set_target_properties(shara_core PROPERTIES CXX_STANDARD 17 CXX_STANDARD_REQUIRED ON)

if(CMAKE_CXX_COMPILER_ID MATCHES "GNU|Clang")
    target_compile_options(shara_core PRIVATE -Wall -Wextra)
endif()

if(SHARA_BUILD_TESTS)
    enable_testing()
    add_executable(shara_core_tests tests/test_main.cpp)
    target_link_libraries(shara_core_tests PRIVATE shara_core)
    target_include_directories(shara_core_tests PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/src)
    target_compile_features(shara_core_tests PRIVATE cxx_std_17)
    add_test(NAME shara_core_tests COMMAND shara_core_tests)
endif()
