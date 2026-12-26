cmake_minimum_required(VERSION 3.20)
project(ScreenLensDesktop LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")

if(MSVC)
    add_compile_definitions(UNICODE _UNICODE)
    add_compile_options(/utf-8 /EHsc /O2 /W3 /permissive-)
endif()

# Reuse the already-cloned OpenNMT/CTranslate2 v4.7.1 source tree from screenlens-v2!
set(CT2_SRC "${CMAKE_CURRENT_SOURCE_DIR}/../screenlens-v2/native/CTranslate2" CACHE PATH "Path to CTranslate2 source")
set(WITH_MKL OFF CACHE BOOL "" FORCE)
set(WITH_OPENBLAS OFF CACHE BOOL "" FORCE)
set(WITH_RUY ON CACHE BOOL "" FORCE)
set(WITH_CUDA OFF CACHE BOOL "" FORCE)
set(WITH_DNNL OFF CACHE BOOL "" FORCE)
set(WITH_ACCELERATE OFF CACHE BOOL "" FORCE)
set(OPENMP_RUNTIME "NONE" CACHE STRING "" FORCE)
set(ENABLE_CPU_DISPATCH ON CACHE BOOL "" FORCE)
set(BUILD_CLI OFF CACHE BOOL "" FORCE)
set(BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

add_subdirectory("${CT2_SRC}" "${CMAKE_BINARY_DIR}/ct2-build" EXCLUDE_FROM_ALL)

set(ORT_INC "${CMAKE_CURRENT_SOURCE_DIR}/third_party/ocr/ort/onnxruntime-win-x64-1.20.1/include")

add_executable(ScreenLens WIN32
    src/main.cpp
    src/config.cpp
    src/language_router.cpp
    src/cache.cpp
    src/spm_tokenizer.cpp
    src/ct2_engine.cpp
    src/win_capture.cpp
    src/win_ocr.cpp
    src/rapid_ocr.cpp
    src/json_stream.cpp
    src/online_client.cpp
    src/overlay_window.cpp
    src/floating_bubble.cpp
    src/region_selector.cpp
    src/hooks.cpp
    src/translator_service.cpp
    src/settings_window.cpp
    res/app.rc
    res/app.manifest
)

target_include_directories(ScreenLens PRIVATE
    src
    "${CT2_SRC}/include"
    "${ORT_INC}"
)

target_link_libraries(ScreenLens PRIVATE
    ctranslate2
    d2d1
    dwrite
    dwmapi
    comctl32
    winhttp
    shell32
    ole32
    windowsapp
)
if(MSVC)
    target_compile_options(ScreenLens PRIVATE /Z7)
    target_link_options(ScreenLens PRIVATE /DEBUG /OPT:REF /OPT:ICF)
endif()

# Standalone headless self-test binary to verify tokenizer + CTranslate2 int8 + router + SSE parser
add_executable(screenlens_selftest
    src/selftest.cpp
    src/config.cpp
    src/language_router.cpp
    src/cache.cpp
    src/spm_tokenizer.cpp
    src/ct2_engine.cpp
    src/json_stream.cpp
)
target_include_directories(screenlens_selftest PRIVATE
    src
    "${CT2_SRC}/include"
)
target_link_libraries(screenlens_selftest PRIVATE
    ctranslate2
    shell32
    ole32
)

add_executable(screenlens_e2e
    src/e2e_bench.cpp
    src/config.cpp
    src/language_router.cpp
    src/cache.cpp
    src/spm_tokenizer.cpp
    src/ct2_engine.cpp
    src/win_capture.cpp
    src/win_ocr.cpp
    src/json_stream.cpp
)
target_include_directories(screenlens_e2e PRIVATE
    src
    "${CT2_SRC}/include"
)
target_link_libraries(screenlens_e2e PRIVATE
    ctranslate2
    d2d1
    dwrite
    windowscodecs
    shell32
    ole32
    windowsapp
)
