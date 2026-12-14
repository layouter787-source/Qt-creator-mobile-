cmake_minimum_required(VERSION 3.22.1)

project(qtcm_pty LANGUAGES CXX)

add_library(qtcm_pty SHARED terminal_pty.cpp)

target_compile_features(qtcm_pty PRIVATE cxx_std_17)
target_compile_options(qtcm_pty PRIVATE -Wall -Wextra -Werror=return-type)
target_link_libraries(qtcm_pty android log)
