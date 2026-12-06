cmake_minimum_required(VERSION 4.0)
project(tina_cmake_smoke LANGUAGES C CXX)

# Exercises resource discovery and recursive ELF execution after linker64 launch.
include(CheckCXXSourceCompiles)
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)
check_cxx_source_compiles("int main() { static_assert(sizeof(void*) == 8); }" TINA_HAS_64_BIT_CXX)
unset(CMAKE_TRY_COMPILE_TARGET_TYPE)
if(NOT TINA_HAS_64_BIT_CXX)
    message(FATAL_ERROR "CMake compiler subprocess smoke check failed")
endif()
execute_process(COMMAND "${CMAKE_COMMAND}" -E echo recursive-cmake-ok
                OUTPUT_VARIABLE recursive_output OUTPUT_STRIP_TRAILING_WHITESPACE
                COMMAND_ERROR_IS_FATAL ANY)
if(NOT recursive_output STREQUAL "recursive-cmake-ok")
    message(FATAL_ERROR "Recursive CMake execution failed: ${recursive_output}")
endif()

add_executable(tina_cmake_smoke main.cpp)
target_compile_features(tina_cmake_smoke PRIVATE cxx_std_17)
add_custom_command(TARGET tina_cmake_smoke POST_BUILD
    COMMAND "${CMAKE_COMMAND}" -E echo generated-command-ok
    VERBATIM)
enable_testing()
add_test(NAME runs COMMAND tina_cmake_smoke)
install(TARGETS tina_cmake_smoke RUNTIME DESTINATION bin)
set(CPACK_PACKAGE_VERSION "1.0.0")
include(CPack)
