cmake_minimum_required(VERSION 3.22.1)
project(karaoke_native CXX)
add_library(karaoke_native SHARED aaudio_io.cpp)
target_link_libraries(karaoke_native aaudio log)
