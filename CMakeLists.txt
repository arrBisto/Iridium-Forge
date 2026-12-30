cmake_minimum_required(VERSION 3.24)
if(ANDROID AND NOT DEFINED ANDROID_PLATFORM)
    set(ANDROID_PLATFORM "android-26" CACHE STRING "Minimum Android API level for native-core (libaaudio)")
endif()
project(IridiumForgeNative LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

option(FORGE_FETCH_UPSTREAM "Fetch upstream ecosystem libraries via FetchContent" OFF)
option(FORGE_ENABLE_LLAMA "Fetch and link llama.cpp into libiridium_forge.so" ON)
option(FORGE_ENABLE_OPENCL "Enable Adreno OpenCL prefill backend for llama.cpp" OFF)
option(FORGE_ENABLE_VULKAN "Enable Vulkan GPU prefill backend for llama.cpp" OFF)
option(FORGE_ENABLE_LIBARCHIVE "Fetch and link libarchive + liblzma for native .tar.xz extraction" ON)
set(CRAFT_BRIDGE_LIB "" CACHE FILEPATH "Path to prebuilt libcraft_bridge.a")

if(ANDROID_ABI STREQUAL "arm64-v8a" OR CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64")
    add_compile_options(-O3 -march=armv8.2-a+simd)
endif()

if(FORGE_FETCH_UPSTREAM)
    include(FetchContent)

    set(CMAKE_POLICY_VERSION_MINIMUM "3.5" CACHE STRING "" FORCE)
    set(CMAKE_THREAD_LIBS_INIT "-pthread" CACHE STRING "" FORCE)
    set(CMAKE_HAVE_THREADS_LIBRARY 1 CACHE INTERNAL "" FORCE)
    set(CMAKE_USE_WIN32_THREADS_INIT 0 CACHE INTERNAL "" FORCE)
    set(CMAKE_USE_PTHREADS_INIT 1 CACHE INTERNAL "" FORCE)
    set(THREADS_PREFER_PTHREAD_FLAG ON CACHE BOOL "" FORCE)

    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

    FetchContent_Declare(simdjson
        GIT_REPOSITORY https://github.com/simdjson/simdjson.git
        GIT_TAG        v3.10.1
        GIT_SHALLOW    TRUE
    )
    set(SIMDJSON_EXCEPTIONS OFF CACHE BOOL "" FORCE)

    FetchContent_Declare(xxhash
        GIT_REPOSITORY https://github.com/Cyan4973/xxHash.git
        GIT_TAG        v0.8.2
        GIT_SHALLOW    TRUE
        SOURCE_SUBDIR  cmake_unofficial
    )
    set(XXHASH_BUILD_XXHSUM OFF CACHE BOOL "" FORCE)

    FetchContent_MakeAvailable(simdjson xxhash)

    if(FORGE_ENABLE_LIBARCHIVE)
        # 1. Fetch tukaani-project/xz (liblzma) for arm64-v8a .xz decompression without /system/bin/xz
        FetchContent_Declare(xz
            GIT_REPOSITORY https://github.com/tukaani-project/xz.git
            GIT_TAG        v5.6.3
            GIT_SHALLOW    TRUE
        )
        set(XZ_THREADS "no" CACHE STRING "" FORCE)
        set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
        set(XZ_NLS OFF CACHE BOOL "" FORCE)
        set(XZ_DOC OFF CACHE BOOL "" FORCE)
        set(XZ_TOOL_XZ OFF CACHE BOOL "" FORCE)
        set(XZ_TOOL_XZDEC OFF CACHE BOOL "" FORCE)
        set(XZ_TOOL_LZMADEC OFF CACHE BOOL "" FORCE)
        set(XZ_TOOL_LZMAINFO OFF CACHE BOOL "" FORCE)
        set(XZ_TOOL_SCRIPTS OFF CACHE BOOL "" FORCE)
        FetchContent_MakeAvailable(xz)

        # 2. Fetch libarchive wired statically to liblzma (and NDK zlib)
        set(ENABLE_LZMA ON CACHE BOOL "" FORCE)
        set(ENABLE_ZLIB ON CACHE BOOL "" FORCE)
        set(ENABLE_BZip2 OFF CACHE BOOL "" FORCE)
        set(ENABLE_ZSTD OFF CACHE BOOL "" FORCE)
        set(ENABLE_LZ4 OFF CACHE BOOL "" FORCE)
        set(ENABLE_LZO OFF CACHE BOOL "" FORCE)
        set(ENABLE_LIBB2 OFF CACHE BOOL "" FORCE)
        set(ENABLE_OPENSSL OFF CACHE BOOL "" FORCE)
        set(ENABLE_NETTLE OFF CACHE BOOL "" FORCE)
        set(ENABLE_MBEDTLS OFF CACHE BOOL "" FORCE)
        set(ENABLE_LIBXML2 OFF CACHE BOOL "" FORCE)
        set(ENABLE_EXPAT OFF CACHE BOOL "" FORCE)
        set(ENABLE_ICONV OFF CACHE BOOL "" FORCE)
        set(ENABLE_ACL OFF CACHE BOOL "" FORCE)
        set(ENABLE_XATTR OFF CACHE BOOL "" FORCE)
        set(ENABLE_TEST OFF CACHE BOOL "" FORCE)
        set(ENABLE_TAR OFF CACHE BOOL "" FORCE)
        set(ENABLE_CPIO OFF CACHE BOOL "" FORCE)
        set(ENABLE_CAT OFF CACHE BOOL "" FORCE)
        set(ENABLE_UNZIP OFF CACHE BOOL "" FORCE)
        set(ENABLE_INSTALL OFF CACHE BOOL "" FORCE)

        set(LIBLZMA_FOUND TRUE CACHE BOOL "" FORCE)
        set(LIBLZMA_INCLUDE_DIR "${xz_SOURCE_DIR}/src/liblzma/api" CACHE PATH "" FORCE)
        set(LIBLZMA_LIBRARY liblzma CACHE STRING "" FORCE)
        set(LIBLZMA_HAS_AUTO_DECODER TRUE CACHE INTERNAL "")
        set(LIBLZMA_HAS_EASY_ENCODER TRUE CACHE INTERNAL "")
        set(LIBLZMA_HAS_LZMA_PRESET TRUE CACHE INTERNAL "")

        FetchContent_Declare(libarchive
            GIT_REPOSITORY https://github.com/libarchive/libarchive.git
            GIT_TAG        v3.7.7
            GIT_SHALLOW    TRUE
        )
        FetchContent_MakeAvailable(libarchive)

        if(TARGET archive_static AND TARGET liblzma)
            target_include_directories(archive_static PUBLIC "${xz_SOURCE_DIR}/src/liblzma/api")
            target_link_libraries(archive_static PRIVATE liblzma)
            target_compile_definitions(archive_static PUBLIC
                HAVE_LIBLZMA=1
                HAVE_LZMA_H=1
            )
        endif()
    endif()

    if(FORGE_ENABLE_LLAMA)
        FetchContent_Declare(llama_cpp
            GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
            GIT_TAG        v1.0.0
            GIT_SHALLOW    TRUE
        )
        set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
        set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
        set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
        set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
        set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
        set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
        set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
        set(GGML_OPENCL ${FORGE_ENABLE_OPENCL} CACHE BOOL "" FORCE)
        set(GGML_VULKAN ${FORGE_ENABLE_VULKAN} CACHE BOOL "" FORCE)

        FetchContent_MakeAvailable(llama_cpp)
    endif()
endif()

add_subdirectory(native-core)
