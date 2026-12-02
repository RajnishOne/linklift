# QuickJS runtime (MIT) used by yt-dlp for YouTube JS challenges. Moves to engine-python (E4).
cmake_minimum_required(VERSION 3.22.1)

project("linklift-qjs")

set(CMAKE_C_STANDARD 99)
set(CMAKE_CXX_STANDARD 17)

# Same flags QuickJS was built with when it shared a CMake project with LAME (keep -O3: it runs
# yt-dlp's YouTube JS challenges).
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O3 -DHAVE_CONFIG_H -fvisibility=hidden -Wno-attributes")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -O3 -fvisibility=hidden")

set(QJS_DIR ${CMAKE_CURRENT_SOURCE_DIR}/quickjs)

set(QJS_SOURCES
    ${QJS_DIR}/dtoa.c
    ${QJS_DIR}/libregexp.c
    ${QJS_DIR}/libunicode.c
    ${QJS_DIR}/quickjs.c
    ${QJS_DIR}/quickjs-libc.c
    ${QJS_DIR}/gen/repl.c
    ${QJS_DIR}/gen/standalone.c
    ${QJS_DIR}/qjs.c
)

add_executable(
    qjs
    ${QJS_SOURCES}
)

set_target_properties(qjs PROPERTIES
    OUTPUT_NAME "qjs"
    PREFIX "lib"
    SUFFIX ".so"
    C_STANDARD 11
)

target_compile_definitions(qjs PRIVATE _GNU_SOURCE QUICKJS_NG_BUILD)
target_compile_options(qjs PRIVATE -funsigned-char -Wno-implicit-fallthrough -Wno-sign-compare)
target_include_directories(qjs PRIVATE ${QJS_DIR})
target_link_libraries(qjs PRIVATE m dl)

