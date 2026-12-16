add_library(amatch_workspace STATIC workspace_guard.cpp workspace_files.cpp)
target_include_directories(amatch_workspace PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_features(amatch_workspace PUBLIC cxx_std_20)
target_compile_options(amatch_workspace PRIVATE -Wall -Wextra -Werror=return-type)
