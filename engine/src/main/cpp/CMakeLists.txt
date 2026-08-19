cmake_minimum_required(VERSION 3.22)
project(maxmath_engine CXX)

add_library(maxmath_engine SHARED maxmath_engine.cpp)
target_compile_features(maxmath_engine PRIVATE cxx_std_17)
target_link_options(maxmath_engine PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

find_library(log-lib log)
target_link_libraries(maxmath_engine ${log-lib})
