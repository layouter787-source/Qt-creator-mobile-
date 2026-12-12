cmake_minimum_required(VERSION 3.22.1)

project(qtcm_engine LANGUAGES CXX)

add_library(qtcm_engine SHARED
    src/Document.cpp
    src/JniBridge.cpp
)

target_include_directories(qtcm_engine
    PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_compile_features(qtcm_engine PRIVATE cxx_std_17)

target_compile_options(qtcm_engine PRIVATE
    -Wall
    -Wextra
    -Wpedantic
)

find_library(android_log_lib log)
target_link_libraries(qtcm_engine PRIVATE ${android_log_lib})
