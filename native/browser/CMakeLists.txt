# jmail-browser: the browser host (ARCHITECTURE.md 11.4, 14.3). CEF's bootstrap.exe, renamed to jmail-browser.exe, sets
# up the Windows sandbox and loads jmail-browser.dll, which exports RunWinMain. On Linux the host is an executable of its
# own; the sandbox is chrome-sandbox beside it, or user namespaces. Configure with -DCEF_ROOT=<distribution>.
# macOS has no host: a window of another process cannot go into JMail's (11.5).
cmake_minimum_required(VERSION 3.21)
set(CMAKE_CONFIGURATION_TYPES Release Debug CACHE STRING "" FORCE)
project(jmail_browser CXX C)

if(NOT CEF_ROOT)
  message(FATAL_ERROR "Set CEF_ROOT to the CEF binary distribution")
endif()
set(USE_SANDBOX ON CACHE BOOL "" FORCE)
list(APPEND CMAKE_MODULE_PATH "${CEF_ROOT}/cmake")
find_package(CEF REQUIRED)

add_subdirectory(${CEF_LIBCEF_DLL_WRAPPER_PATH} libcef_dll_wrapper)
ADD_LOGICAL_TARGET("libcef_lib" "${CEF_LIB_DEBUG}" "${CEF_LIB_RELEASE}")

if(OS_LINUX)
  list(REMOVE_ITEM CEF_LINKER_FLAGS "-Wl,-rpath,.")  # libraries come from beside the host, never from the current folder
  add_executable(jmail-browser src/host.cc src/frames.cc)
  SET_EXECUTABLE_TARGET_PROPERTIES(jmail-browser)
elseif(OS_WINDOWS)
  add_library(jmail-browser SHARED src/host.cc src/frames.cc)
  SET_LIBRARY_TARGET_PROPERTIES(jmail-browser)
else()
  message(FATAL_ERROR "The browser host is for Windows and Linux")
endif()
target_compile_features(jmail-browser PRIVATE cxx_std_20)
add_dependencies(jmail-browser libcef_dll_wrapper)
target_link_libraries(jmail-browser libcef_lib libcef_dll_wrapper ${CEF_STANDARD_LIBS})

set(OUT "${CMAKE_BINARY_DIR}/out")
set_target_properties(jmail-browser PROPERTIES RUNTIME_OUTPUT_DIRECTORY_RELEASE "${OUT}" RUNTIME_OUTPUT_DIRECTORY_DEBUG "${OUT}")
COPY_FILES(jmail-browser "${CEF_BINARY_FILES}" "${CEF_BINARY_DIR}" "${OUT}")
COPY_FILES(jmail-browser "${CEF_RESOURCE_FILES}" "${CEF_RESOURCE_DIR}" "${OUT}")

if(OS_LINUX)
  target_link_libraries(jmail-browser X11)
  # The libraries lie beside the host, wherever it is started from. libcef.so carries its symbols: over a gigabyte that
  # nobody needs in a package.
  set_target_properties(jmail-browser PROPERTIES INSTALL_RPATH "$ORIGIN" BUILD_WITH_INSTALL_RPATH TRUE)
  add_custom_command(TARGET jmail-browser POST_BUILD COMMAND ${CMAKE_STRIP} --strip-unneeded "${OUT}/libcef.so" VERBATIM)
  return()
endif()

add_custom_command(TARGET jmail-browser POST_BUILD
  COMMAND ${CMAKE_COMMAND} -E copy_if_different "${CEF_BINARY_DIR}/bootstrap.exe" "${OUT}/jmail-browser.exe"
  VERBATIM)
# The sandboxed sub-processes (LPAC) must read the host's directory; CEF's own builds grant this (SET_LPAC_ACLS).
# Under C:\Program Files the installer's directory already allows it; under a user profile it must be granted.
add_custom_command(TARGET jmail-browser POST_BUILD
  COMMAND icacls "${OUT}" /grant "*S-1-15-2-2:(OI)(CI)(RX)" /Q
  VERBATIM)
