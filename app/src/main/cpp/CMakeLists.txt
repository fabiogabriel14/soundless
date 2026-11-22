cmake_minimum_required(VERSION 3.22.1)
project(soundless_whisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../native/whisper.cpp)

# whisper.cpp + ggml estáticos dentro de uma única .so
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
add_subdirectory(${WHISPER_DIR} whisper EXCLUDE_FROM_ALL)

add_library(soundless_whisper SHARED whisper_jni.cpp)
target_link_libraries(soundless_whisper PRIVATE whisper log android)
target_compile_options(soundless_whisper PRIVATE -O3 -fvisibility=hidden)
target_link_options(soundless_whisper PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
