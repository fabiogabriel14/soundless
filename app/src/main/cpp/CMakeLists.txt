cmake_minimum_required(VERSION 3.22.1)
project(soundless_whisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../native/whisper.cpp)

# whisper.cpp + ggml como bibliotecas compartilhadas, com o núcleo de CPU em
# várias versões (ARMv8.0, ARMv8.2 com dotprod/fp16, ARMv8.6 com i8mm, ARMv9 com SVE2/SME).
# Em tempo de execução carregamos a mais rápida que o processador do aparelho suporta.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)

# páginas de 16 KB (exigência do Android 15+) em todas as .so
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
set(CMAKE_MODULE_LINKER_FLAGS "${CMAKE_MODULE_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

# os módulos de CPU vão para a mesma pasta das outras .so (o Gradle empacota tudo dali)
if (CMAKE_LIBRARY_OUTPUT_DIRECTORY)
    set(CMAKE_RUNTIME_OUTPUT_DIRECTORY ${CMAKE_LIBRARY_OUTPUT_DIRECTORY})
endif()

# Android não carrega .so com versão no nome (libwhisper.so.1): sem SONAME versionado
set(CMAKE_PLATFORM_NO_VERSIONED_SONAME ON)

add_subdirectory(${WHISPER_DIR} whisper)
# biblioteca extra do whisper.cpp que não usamos
if (TARGET parakeet)
    set_target_properties(parakeet PROPERTIES EXCLUDE_FROM_ALL ON)
endif()

add_library(soundless_whisper SHARED whisper_jni.cpp)
target_link_libraries(soundless_whisper PRIVATE whisper ggml ggml-base log android)
target_compile_options(soundless_whisper PRIVATE -O3 -fvisibility=hidden)
target_link_options(soundless_whisper PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
