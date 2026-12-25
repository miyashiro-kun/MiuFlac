cmake_minimum_required(VERSION 3.22.1)
project(miuflac C)
add_library(miuflac SHARED mp3.c)
target_compile_options(miuflac PRIVATE -O3)
target_link_options(miuflac PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(miuflac m)

# MP3 encoder (LAME 3.100), source is downloaded by Gradle
file(GLOB LAME_SRC ${CMAKE_CURRENT_SOURCE_DIR}/lame-3.100/libmp3lame/*.c)
target_sources(miuflac PRIVATE mp3enc.c ${LAME_SRC})
target_include_directories(miuflac PRIVATE . lame-3.100/include lame-3.100/libmp3lame)
target_compile_definitions(miuflac PRIVATE HAVE_CONFIG_H)
