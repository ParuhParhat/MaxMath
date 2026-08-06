cmake_minimum_required(VERSION 3.22)
project(maxmath_engine CXX)

add_library(maxmath_engine SHARED maxmath_engine.cpp)
target_compile_features(maxmath_engine PRIVATE cxx_std_17)

find_library(log-lib log)
target_link_libraries(maxmath_engine ${log-lib})
