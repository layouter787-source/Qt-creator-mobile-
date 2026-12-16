cmake_minimum_required(VERSION 3.22.1)

project(amatch_native_core LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

option(AMATCH_NATIVE_CORE_HOST_TESTS "Build native-core tests on the host" OFF)

add_subdirectory(modules/workspace)
add_subdirectory(modules/project)
add_subdirectory(modules/build)

if(ANDROID)
    add_library(amatch_core SHARED jni/native_core_jni.cpp)
    target_compile_options(amatch_core PRIVATE -Wall -Wextra -Werror=return-type)
    target_link_libraries(
        amatch_core
        PRIVATE
            amatch_workspace
            amatch_project_model
            amatch_build_graph
            log
    )
endif()

if(AMATCH_NATIVE_CORE_HOST_TESTS)
    enable_testing()
    add_executable(amatch_native_core_tests tests/native_core_tests.cpp)
    target_link_libraries(
        amatch_native_core_tests
        PRIVATE
            amatch_workspace
            amatch_project_model
            amatch_build_graph
    )
    target_compile_options(amatch_native_core_tests PRIVATE -Wall -Wextra -Werror=return-type)
    add_test(NAME amatch_native_core_tests COMMAND amatch_native_core_tests)
endif()
