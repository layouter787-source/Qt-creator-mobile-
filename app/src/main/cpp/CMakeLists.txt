cmake_minimum_required(VERSION 3.22.1)

project(amatch_pty LANGUAGES CXX)

# A logica do PTY fica em pty_core.cpp (sem JNI), que tambem e compilado e testado no host pela CI.
add_library(amatch_pty SHARED terminal_pty.cpp pty_core.cpp)

target_compile_features(amatch_pty PRIVATE cxx_std_20)
target_compile_options(amatch_pty PRIVATE -Wall -Wextra -Werror=return-type)
target_link_libraries(amatch_pty android log)
