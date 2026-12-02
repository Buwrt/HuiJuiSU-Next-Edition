cmake_minimum_required(VERSION 3.18)
project(hsud CXX C)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# ===== xz 子项目 =====
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
add_subdirectory(external/xz EXCLUDE_FROM_ALL)

# ===== 提取通用源文件 =====
file(GLOB BOOT_SRC   ${CMAKE_CURRENT_SOURCE_DIR}/boot/*.cpp)
file(GLOB ZOPFLI_SRC ${CMAKE_CURRENT_SOURCE_DIR}/external/zopfli/src/zopfli/*.c)
list(FILTER ZOPFLI_SRC EXCLUDE REGEX "zopfli_bin\\.c$")

set(COMMON_SRC
    ${BOOT_SRC}
    ${ZOPFLI_SRC}
    external/mincrypt/sha.c
    external/mincrypt/sha256.c
    external/lz4/lib/lz4.c
    external/lz4/lib/lz4hc.c
    external/lz4/lib/lz4frame.c
    external/lz4/lib/xxhash.c
    external/bzip2/blocksort.c
    external/bzip2/bzlib.c
    external/bzip2/compress.c
    external/bzip2/crctable.c
    external/bzip2/decompress.c
    external/bzip2/huffman.c
    external/bzip2/randtable.c
    external/dtc/libfdt/fdt.c
    external/dtc/libfdt/fdt_ro.c
    external/dtc/libfdt/fdt_rw.c
    external/dtc/libfdt/fdt_strerror.c
    external/dtc/libfdt/fdt_sw.c
    external/dtc/libfdt/fdt_wip.c
    external/dtc/libfdt/fdt_empty_tree.c
    external/dtc/libfdt/fdt_addresses.c
    external/dtc/libfdt/fdt_overlay.c
)

set(COMMON_INCLUDES
    ${CMAKE_CURRENT_SOURCE_DIR}/boot
    ${CMAKE_CURRENT_SOURCE_DIR}/external/mincrypt/include
    ${CMAKE_CURRENT_SOURCE_DIR}/external/lz4/lib
    ${CMAKE_CURRENT_SOURCE_DIR}/external/bzip2
    ${CMAKE_CURRENT_SOURCE_DIR}/external/dtc/libfdt
    ${CMAKE_CURRENT_SOURCE_DIR}/external/xz/src/liblzma/api
    ${CMAKE_CURRENT_SOURCE_DIR}/external/zopfli/src
)

# ==========================================
# 🚀 环境隔离编译
# ==========================================
if(ANDROID)
    # --- Android (NDK) 编译：生成 JNI 动态库 ---
    set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -fPIE -fPIC -Os -s -Wno-everything")
    set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -fPIE -fPIC -Os -s -w")
    set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} -pie")

    # ==========================================================
    # KernelPatch / APatch 内核级 Root 主通道（Root 内核层改造新增）
    # Gradle 的 externalNativeBuild 实际指向本文件，所以必须在此注册，
    # 否则 libhuijui_kp.so 不会进入 APK，SuperCall 与 KPM 全部失效。
    # app/src/main/cpp/CMakeLists.txt 仅作为独立构建入口保留。
    # ==========================================================
    add_library(huijui_kp SHARED
        ${CMAKE_CURRENT_SOURCE_DIR}/../../../app/src/main/cpp/huijui_kp_bridge.cpp)
    target_include_directories(huijui_kp PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/../../../app/src/main/cpp
        ${CMAKE_CURRENT_SOURCE_DIR}/../uapi)
    target_compile_definitions(huijui_kp PRIVATE ANDROID=1)
    target_link_libraries(huijui_kp log)
    # Android 15+ 16KB 页对齐
    target_link_options(huijui_kp PRIVATE
        "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")

    file(GLOB SHIM_SRC ${CMAKE_CURRENT_SOURCE_DIR}/shim/*.cpp)
    # Keep the legacy JNI patcher out of the APK. The active Kotlin offline patcher
    # performs bounded parsing and round-trip validation; this older export does not.
    list(FILTER SHIM_SRC EXCLUDE REGEX "jni_wrapper\\.cpp$")
    add_library(hsud SHARED ${COMMON_SRC} ${SHIM_SRC} root/hui_root_client.c)
# 🚀 强制启用 16 KB 页面大小 ELF 对齐 (Android 15+ 兼容)
target_link_options(hsud PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")

    target_include_directories(hsud PRIVATE ${COMMON_INCLUDES} ${CMAKE_CURRENT_SOURCE_DIR}/shim)
    target_link_libraries(hsud z log dl liblzma)

    # Executable is packaged in nativeLibraryDir so Android 10+ can execute it.
    # A fresh helper evaluates policy for every command; App threads keep their UID.
    add_executable(hui_su root/hui_su.c root/hui_root_client.c)
    set_target_properties(hui_su PROPERTIES OUTPUT_NAME "libhui_su.so")
    target_link_options(hui_su PRIVATE -static -Os -s
        "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(HUI_HELPER_JNI_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../app/src/main/jniLibs/arm64-v8a)
        add_custom_command(TARGET hui_su POST_BUILD
            COMMAND ${CMAKE_COMMAND} -E make_directory ${HUI_HELPER_JNI_DIR}
            COMMAND ${CMAKE_COMMAND} -E copy $<TARGET_FILE:hui_su> ${HUI_HELPER_JNI_DIR}/libhui_su.so)
    endif()

    # 守护进程
    add_executable(huijuisud huijuiinit/huijuisud.c)
    target_link_options(huijuisud PRIVATE -static -Os -s)

    # Optional init wrapper: preserve stock init handoff and standard module checks
    add_executable(huijuiinit huijuiinit/huijuiinit.c)
    target_link_options(huijuiinit PRIVATE -static -Os -s)


    # 🚀 编译独立的命令行工具 hsud_cli (用于 App 内部调用)
    add_executable(hsud_cli ${COMMON_SRC}
        shim/base_impl.cpp
        shim/stream.cpp
        shim/info.cpp
        shim/result.cpp
        cli_entry.cpp
    )
    set_target_properties(hsud_cli PROPERTIES OUTPUT_NAME "libhsud_cli.so")
    target_include_directories(hsud_cli PRIVATE ${COMMON_INCLUDES} ${CMAKE_CURRENT_SOURCE_DIR}/shim)
    target_link_libraries(hsud_cli z log liblzma)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        add_custom_command(TARGET hsud_cli POST_BUILD
            COMMAND ${CMAKE_COMMAND} -E make_directory ${HUI_HELPER_JNI_DIR}
            COMMAND ${CMAKE_COMMAND} -E copy $<TARGET_FILE:hsud_cli> ${HUI_HELPER_JNI_DIR}/libhsud_cli.so)
    endif()

    # Standard module loader: preserve bytes and require kernel ABI/signature verification.
    add_executable(huijui_insmod insmod/huijui_insmod.c)
    target_link_options(huijui_insmod PRIVATE -static -Os -s)
    
    
    # ============================================================
    # 产物同步到 App 的 assets
    #
    # 🔴 旧路径 ${CMAKE_CURRENT_SOURCE_DIR}/../../assets/exploit 是错的：
    #    core/root/native 往上两级是 core/assets —— 那里不参与打包。
    #    结果就是：所有 C 代码的改动都落进一个没人读的目录，
    #    APK 里一直是手工拷进去的旧二进制（且已经和源码脱节）。
    #    正确路径要往上三级到仓库根，再进 app/src/main/assets/exploit。
    #
    # 只同步 arm64-v8a：真机只有 arm64，把 x86/x86_64 产物写进同名文件
    # 会造成「架构错配 → exec format error」，而构建顺序里最后编译的是 x86_64。
    # ============================================================
    set(HUIJUI_ASSET_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../app/src/main/assets/exploit)

    if(ANDROID_ABI STREQUAL "arm64-v8a")
        foreach(hui_tgt hsud_cli huijuiinit huijuisud huijui_insmod)
            # The JNI library and standalone helpers must both load on 16 KiB pages.
            target_link_options(${hui_tgt} PRIVATE
                "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
            add_custom_command(TARGET ${hui_tgt} POST_BUILD
                COMMAND ${CMAKE_COMMAND} -E make_directory ${HUIJUI_ASSET_DIR}
                COMMAND ${CMAKE_COMMAND} -E copy $<TARGET_FILE:${hui_tgt}> ${HUIJUI_ASSET_DIR}/${hui_tgt}
                COMMENT "同步 ${hui_tgt} 到 app assets"
            )
        endforeach()
    endif()

    # 历史 KSU 兼容探测库（只读，已不再是 Root 提供者）。
    # 主通道 huijui_kp 已在 if(ANDROID) 开头注册，此处切勿重复定义同名目标。
    add_library(huijui SHARED
        ${CMAKE_CURRENT_SOURCE_DIR}/../../../app/src/main/cpp/huijui_ksu_bridge.cpp)
    target_link_libraries(huijui log)
    target_link_options(huijui PRIVATE
        "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")

elseif(CMAKE_SYSTEM_NAME STREQUAL "Linux")
    add_executable(hui_su root/hui_su.c root/hui_root_client.c)
    target_compile_options(hui_su PRIVATE -Wall -Wextra -Werror)
    # --- Linux (WSL) 编译：生成独立可执行文件 hsud ---
    set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -Os -s -w -Wno-unused-result -fpermissive")
    set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -Os -s -w")

    # Linux 下需要排除 jni_wrapper.cpp，加上 base/stream 等 shim 文件
    add_executable(hsud_cli ${COMMON_SRC}
        shim/base_impl.cpp
        shim/stream.cpp
        shim/info.cpp
        shim/result.cpp
        cli_entry.cpp
    )
    set_target_properties(hsud_cli PROPERTIES OUTPUT_NAME "hsud")
    target_include_directories(hsud_cli PRIVATE ${COMMON_INCLUDES} ${CMAKE_CURRENT_SOURCE_DIR}/shim)
    target_link_libraries(hsud_cli z liblzma)
else()
    message(FATAL_ERROR "Unsupported native build platform: ${CMAKE_SYSTEM_NAME}")
endif()
