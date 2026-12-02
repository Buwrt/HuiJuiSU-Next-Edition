# 说明：本文件不是 Android Gradle 构建入口。
# app/build.gradle.kts 已把 externalNativeBuild.cmake.path 指向
# core/root/native/CMakeLists.txt，实际参与 APK 构建的 native 目标
# （hsud / hui_su / hsud_cli / huijui_kp / huijui）都在那里声明。
# 本文件保留作为独立 CMake 工程的说明，请勿把新库只加在这里。
cmake_minimum_required(VERSION 3.18.1)
project("huijui")

# 引入 JNI 和 Log 库
find_library(log-lib log)

# ============================================================
# 主通道：KernelPatch / APatch 内核级 Root + KPM
# 协议头位于仓库 core/root/uapi/，由本 JNI 库通过 SuperCall(syscall 45)
# 与注入到 boot 内核镜像的 kpimg 通信。
# ============================================================
add_library(huijui_kp SHARED huijui_kp_bridge.cpp)
target_include_directories(huijui_kp PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/../../../../core/root/uapi)
target_compile_definitions(huijui_kp PRIVATE ANDROID=1)
target_compile_options(huijui_kp PRIVATE -Wall -Wextra -Werror)
# Android 15+ 16KB 页对齐
target_link_options(huijui_kp PRIVATE
    "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
target_link_libraries(huijui_kp ${log-lib})

# ============================================================
# 兼容探测（只读）：保留历史 KSU 通道的存活探测能力。
# KernelSU 不是本项目上游，也不是 Root 提供者；这里只做环境兼容识别，
# 不再提供 escalateRoot 主动提权，所有提权统一走 huijui_kp。
# ============================================================
add_library(huijui SHARED huijui_ksu_bridge.cpp)
target_compile_options(huijui PRIVATE -Wall -Wextra -Werror)
target_link_options(huijui PRIVATE
    "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
target_link_libraries(huijui ${log-lib})
