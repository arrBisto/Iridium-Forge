cmake_minimum_required(VERSION 3.24)
project(IridiumForgeNative LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

option(FORGE_FETCH_UPSTREAM "Fetch upstream ecosystem libraries via FetchContent" OFF)
option(FORGE_ENABLE_OPENCL "Enable Adreno OpenCL prefill backend for llama.cpp" ON)
set(CRAFT_BRIDGE_LIB "" CACHE FILEPATH "Path to prebuilt libcraft_bridge.a")

if(ANDROID_ABI STREQUAL "arm64-v8a" OR CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64")
    add_compile_options(-O3 -march=armv8.2-a+simd -fvisibility=hidden)
endif()

add_compile_options(
    -fno-exceptions
    -fno-rtti
    -Wall
    -Wextra
    -Werror=return-type
    -ffunction-sections
    -fdata-sections
)

if(FORGE_FETCH_UPSTREAM)
    include(FetchContent)

    FetchContent_Declare(cordis_cpp
        GIT_REPOSITORY https://github.com/arrBisto/Cordis-cpp.git
        GIT_TAG        main
        GIT_SHALLOW    TRUE
    )
    FetchContent_Declare(apocrypha_cpp
        GIT_REPOSITORY https://github.com/arrBisto/apocrypha-cpp.git
        GIT_TAG        main
        GIT_SHALLOW    TRUE
    )
    FetchContent_Declare(kortex
        GIT_REPOSITORY https://github.com/arrBisto/Kortex.git
        GIT_TAG        main
        GIT_SHALLOW    TRUE
    )
    FetchContent_Declare(simdjson
        GIT_REPOSITORY https://github.com/simdjson/simdjson.git
        GIT_TAG        v3.10.1
        GIT_SHALLOW    TRUE
    )
    FetchContent_Declare(xxhash
        GIT_REPOSITORY https://github.com/Cyan4973/xxHash.git
        GIT_TAG        v0.8.2
        GIT_SHALLOW    TRUE
    )
    FetchContent_Declare(eigen
        GIT_REPOSITORY https://gitlab.com/libeigen/eigen.git
        GIT_TAG        3.4.0
        GIT_SHALLOW    TRUE
    )
    FetchContent_Declare(llama_cpp
        GIT_REPOSITORY https://github.com/ggerganov/llama.cpp.git
        GIT_TAG        master
        GIT_SHALLOW    TRUE
    )

    set(SIMDJSON_EXCEPTIONS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(GGML_OPENCL ${FORGE_ENABLE_OPENCL} CACHE BOOL "" FORCE)

    FetchContent_MakeAvailable(simdjson xxhash)
endif()

add_subdirectory(native-core)
