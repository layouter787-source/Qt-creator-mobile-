add_library(amatch_build_graph STATIC build_graph.cpp)
target_include_directories(amatch_build_graph PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_features(amatch_build_graph PUBLIC cxx_std_20)
target_compile_options(amatch_build_graph PRIVATE -Wall -Wextra -Werror=return-type)
