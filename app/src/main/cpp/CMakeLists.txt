cmake_minimum_required(VERSION 3.22.1)
project(screenlens_ct2 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
add_compile_options(-fPIC -ffunction-sections -fdata-sections)

# Static CTranslate2 + Ruy ARM64 backend compiled directly into one lean shared library.
set(CT2_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../native/CTranslate2")

set(WITH_MKL OFF CACHE BOOL "" FORCE)
set(WITH_DNNL OFF CACHE BOOL "" FORCE)
set(WITH_ACCELERATE OFF CACHE BOOL "" FORCE)
set(WITH_OPENBLAS OFF CACHE BOOL "" FORCE)
set(WITH_RUY ON CACHE BOOL "" FORCE)
set(WITH_CUDA OFF CACHE BOOL "" FORCE)
set(WITH_CUDNN OFF CACHE BOOL "" FORCE)
set(WITH_HIP OFF CACHE BOOL "" FORCE)
set(WITH_TENSOR_PARALLEL OFF CACHE BOOL "" FORCE)
set(WITH_FLASH_ATTN OFF CACHE BOOL "" FORCE)
set(OPENMP_RUNTIME "NONE" CACHE STRING "" FORCE)
set(ENABLE_CPU_DISPATCH ON CACHE BOOL "" FORCE)
set(BUILD_CLI OFF CACHE BOOL "" FORCE)
set(BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

add_subdirectory("${CT2_ROOT}" "${CMAKE_CURRENT_BINARY_DIR}/ctranslate2")

add_library(screenlens_ct2 SHARED ct2_jni.cpp)

target_include_directories(screenlens_ct2 PRIVATE "${CT2_ROOT}/include")
target_compile_options(screenlens_ct2 PRIVATE -O3 -ffunction-sections -fdata-sections -fvisibility=hidden)
target_link_options(screenlens_ct2 PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
target_link_libraries(screenlens_ct2 PRIVATE ctranslate2 log)
