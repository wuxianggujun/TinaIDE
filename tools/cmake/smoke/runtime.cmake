cmake_minimum_required(VERSION 4.0)

if(NOT EXISTS "${CMAKE_ROOT}/Modules/CMake.cmake")
    message(FATAL_ERROR "Relocated CMake Modules missing: ${CMAKE_ROOT}")
endif()
include(CMakeFindDependencyMacro)
message(STATUS "CMAKE_VERSION=${CMAKE_VERSION}; CMAKE_ROOT=${CMAKE_ROOT}")
execute_process(COMMAND "${CMAKE_COMMAND}" -E capabilities
                OUTPUT_VARIABLE capabilities COMMAND_ERROR_IS_FATAL ANY)
string(JSON reported_version GET "${capabilities}" version string)
if(NOT reported_version STREQUAL CMAKE_VERSION)
    message(FATAL_ERROR "Recursive CMake version mismatch: ${reported_version}")
endif()

# A non-executable ELF reproduces the need for linker64 without changing the
# installed tools or requiring an APK installation or app-private directory.
if(NOT DEFINED TINA_SMOKE_WORK)
    set(TINA_SMOKE_WORK "${CMAKE_CURRENT_BINARY_DIR}/runtime-smoke")
endif()
file(MAKE_DIRECTORY "${TINA_SMOKE_WORK}")
set(child "${TINA_SMOKE_WORK}/cmake-no-exec")
file(COPY_FILE "${CMAKE_COMMAND}" "${child}")
file(CHMOD "${child}" PERMISSIONS OWNER_READ OWNER_WRITE GROUP_READ WORLD_READ)
execute_process(COMMAND "${child}" -E echo linker64-child-ok
                OUTPUT_VARIABLE child_output OUTPUT_STRIP_TRAILING_WHITESPACE
                RESULT_VARIABLE child_result)
file(REMOVE "${child}")
if(NOT child_result STREQUAL "0" OR NOT child_output STREQUAL "linker64-child-ok")
    message(FATAL_ERROR "Non-executable ELF child failed: ${child_result} ${child_output}")
endif()
message(STATUS "Android CMake runtime checks passed")
