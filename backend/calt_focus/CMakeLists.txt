cmake_minimum_required(VERSION 3.20)
project(calt_focus LANGUAGES CXX C)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(WEBVIEW2_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/webview2")
set(WEBVIEW2_INCLUDE "${WEBVIEW2_DIR}/include")
set(WEBVIEW2_DLL "${WEBVIEW2_DIR}/x64/WebView2Loader.dll")
set(ENFORCER_SRC "${CMAKE_CURRENT_SOURCE_DIR}/../calt_enforcer/src")
set(SQLITE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../calt_enforcer/third_party/sqlite")

if(NOT EXISTS "${WEBVIEW2_INCLUDE}/WebView2.h")
  message(FATAL_ERROR
    "Missing WebView2.h — run:\\n"
    "  powershell -File scripts/build/fetch_webview2.ps1")
endif()
if(NOT EXISTS "${WEBVIEW2_DLL}")
  message(FATAL_ERROR
    "Missing WebView2Loader.dll — run:\\n"
    "  powershell -File scripts/build/fetch_webview2.ps1")
endif()

add_executable(calt_focus WIN32
  src/main.cpp
  src/app.cpp
  src/webview_host.cpp
  src/tray_icon.cpp
  src/paths.cpp
  src/status_badge.cpp
  src/enforcer_cmd.cpp
  src/embedded_enforcer.cpp
  src/local_bible.cpp
  src/llm_http_proxy.cpp
  src/openjarvis_ctrl.cpp
  src/pc_power.cpp
  src/pc_apps.cpp
  src/telegram_remote.cpp
  ${ENFORCER_SRC}/policy_db.cpp
  ${ENFORCER_SRC}/kill.cpp
  ${ENFORCER_SRC}/owner_lock.cpp
  ${ENFORCER_SRC}/win_service.cpp
  ${ENFORCER_SRC}/foreground.cpp
  ${ENFORCER_SRC}/session_db.cpp
  ${ENFORCER_SRC}/status_writer.cpp
  ${ENFORCER_SRC}/focus_watchdog.cpp
  ${ENFORCER_SRC}/productivity_store.cpp
  ${ENFORCER_SRC}/softland_publish.cpp
  ${ENFORCER_SRC}/softland_tick.cpp
  ${ENFORCER_SRC}/cmd_gateway.cpp
  ${ENFORCER_SRC}/day_rollup.cpp
  ${ENFORCER_SRC}/day_loop.cpp
  ${ENFORCER_SRC}/plan_gate.cpp
  ${ENFORCER_SRC}/life_content.cpp
  ${ENFORCER_SRC}/life_mirrors.cpp
  ${ENFORCER_SRC}/device_block.cpp
  ${ENFORCER_SRC}/tracker_agent.cpp
  ${ENFORCER_SRC}/app_limits.cpp
  ${ENFORCER_SRC}/work_session.cpp
  ${ENFORCER_SRC}/gate_watch.cpp
  ${ENFORCER_SRC}/roadmap_store.cpp
  ${ENFORCER_SRC}/productivity_export.cpp
  ${SQLITE_DIR}/sqlite3.c
)

target_include_directories(calt_focus PRIVATE
  src
  ${ENFORCER_SRC}
  ${SQLITE_DIR}
  ${WEBVIEW2_INCLUDE}
)

target_compile_definitions(calt_focus PRIVATE
  UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX SQLITE_OMIT_LOAD_EXTENSION
)

if(MSVC)
  target_compile_options(calt_focus PRIVATE /W3 /EHsc)
else()
  target_compile_options(calt_focus PRIVATE -Wall -fms-extensions)
  target_link_options(calt_focus PRIVATE -municode)
endif()

target_link_libraries(calt_focus PRIVATE
  ole32
  oleaut32
  user32
  gdi32
  shell32
  advapi32
  comctl32
  shlwapi
  version
  ws2_32
  dwmapi
  winhttp
  powrprof
  wtsapi32
  userenv
)

# Copy loader DLL next to the exe after build
add_custom_command(TARGET calt_focus POST_BUILD
  COMMAND ${CMAKE_COMMAND} -E copy_if_different
    "${WEBVIEW2_DLL}"
    "$<TARGET_FILE_DIR:calt_focus>/WebView2Loader.dll"
  COMMENT "Copy WebView2Loader.dll beside calt_focus.exe"
)
