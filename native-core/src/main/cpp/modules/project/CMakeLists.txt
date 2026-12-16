add_library(amatch_project_model STATIC project_model.cpp)
target_include_directories(amatch_project_model PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_features(amatch_project_model PUBLIC cxx_std_20)
target_compile_options(amatch_project_model PRIVATE -Wall -Wextra -Werror=return-type)
