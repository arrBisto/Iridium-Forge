cmake_minimum_required(VERSION 3.24)

add_library(iridium_forge SHARED
    src/forge_jni.cpp
    src/hippocampus.cpp
    src/secret_vault.cpp
    src/iridium_compiler.cpp
    src/llama_runtime.cpp
    src/voice_engine.cpp
    src/adblock_scraper.cpp
    src/proot_supervisor.cpp
    src/archive_extractor.cpp
)

target_compile_options(iridium_forge
    PRIVATE
        -fno-exceptions
        -fno-rtti
        -fvisibility=hidden
        -Wall
        -Wextra
        -Werror=return-type
        -ffunction-sections
        -fdata-sections
)

target_include_directories(iridium_forge
    PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_link_libraries(iridium_forge
    PRIVATE
        android
        log
        aaudio
        z
)

if(CRAFT_BRIDGE_LIB AND EXISTS "${CRAFT_BRIDGE_LIB}")
    target_link_libraries(iridium_forge PRIVATE "${CRAFT_BRIDGE_LIB}")
    target_compile_definitions(iridium_forge PRIVATE FORGE_HAS_CRAFT_BRIDGE=1)
endif()

if(TARGET simdjson)
    target_link_libraries(iridium_forge PRIVATE simdjson)
    target_compile_definitions(iridium_forge PRIVATE FORGE_HAS_SIMDJSON=1)
endif()

if(TARGET xxHash::xxhash)
    target_link_libraries(iridium_forge PRIVATE xxHash::xxhash)
    target_compile_definitions(iridium_forge PRIVATE FORGE_HAS_XXHASH=1)
elseif(TARGET xxhash)
    target_link_libraries(iridium_forge PRIVATE xxhash)
    target_compile_definitions(iridium_forge PRIVATE FORGE_HAS_XXHASH=1)
endif()

if(TARGET archive_static)
    target_link_libraries(iridium_forge PRIVATE archive_static)
    if(TARGET liblzma)
        target_link_libraries(iridium_forge PRIVATE liblzma)
    endif()
    target_compile_definitions(iridium_forge PRIVATE
        FORGE_HAS_LIBARCHIVE=1
        LIBARCHIVE_STATIC=1
    )
endif()

if(TARGET llama)
    target_link_libraries(iridium_forge PRIVATE llama)
    target_compile_definitions(iridium_forge PRIVATE FORGE_HAS_LLAMA=1)
    if(FORGE_ENABLE_OPENCL)
        target_compile_definitions(iridium_forge PRIVATE FORGE_HAS_OPENCL=1)
    endif()
    if(FORGE_ENABLE_VULKAN)
        target_compile_definitions(iridium_forge PRIVATE FORGE_HAS_VULKAN=1)
    endif()
endif()
