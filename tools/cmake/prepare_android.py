"""Apply the Android runtime adaptations to the pinned upstream CMake sources."""
from __future__ import annotations

import tempfile
from pathlib import Path


def replace_once(path: Path, original: str, replacement: str, expected_count: int = 1) -> None:
    text = path.read_text(encoding="utf-8")
    if text.count(replacement) == expected_count:
        return
    if text.count(original) != expected_count:
        raise ValueError(f"Upstream CMake changed; review Android adaptation in {path}")
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", newline="\n",
                                     dir=path.parent, delete=False) as output:
        output.write(text.replace(original, replacement, expected_count))
        prepared = Path(output.name)
    prepared.replace(path)


def prepare_shell_commands(source: Path) -> None:
    # Commands embedded in Ninja/Make rules are executed by a shell, outside
    # cmUVProcessChain. Keep command launchers separate from ordinary path args.
    header = source / "Source/cmAndroidCommand.h"
    content = r'''#pragma once
#include <string>
#if defined(__ANDROID__)
#  include <android/api-level.h>
#  include <fstream>

inline bool cmAndroidUseSystemLinker()
{
  // Keep the same runtime threshold as NativeExecutableRunner. On Android 9
  // some vendor linkers print their help and return 0 without running the ELF.
  static bool const available = android_get_device_api_level() >= 29;
  return available;
}
#endif

inline std::string cmAndroidShellCommand(std::string const& program,
                                         std::string command)
{
#if defined(__ANDROID__)
  if (!program.empty() && program.front() == '/' &&
      program.compare(0, 8, "/system/") != 0 &&
      program.compare(0, 6, "/apex/") != 0 &&
      program.compare(0, 8, "/vendor/") != 0) {
    std::ifstream executable(program, std::ios::binary);
    char signature[17] = {};
    executable.read(signature, sizeof(signature));
    if (executable.gcount() >= 4 && signature[0] == '\x7f' &&
        signature[1] == 'E' && signature[2] == 'L' && signature[3] == 'F') {
      if (cmAndroidUseSystemLinker()) {
        return "/system/bin/linker64 " + command;
      }
      return command;
    }
    if (executable.gcount() >= 16 &&
        std::string(signature, 16) == "#!/system/bin/sh") {
      return "/system/bin/sh " + command;
    }
  }
#endif
  return command;
}
'''
    if not header.is_file() or header.read_text(encoding="utf-8") != content:
        header.write_text(content, encoding="utf-8", newline="\n")

    for name in ("cmRulePlaceholderExpander", "cmGlobalNinjaGenerator",
                 "cmNinjaTargetGenerator", "cmNinjaNormalTargetGenerator", "cmLocalNinjaGenerator",
                 "cmLocalUnixMakefileGenerator3"):
        path = source / f"Source/{name}.cxx"
        replace_once(path, f'#include "{name}.h"',
                     f'#include "{name}.h"\n#include "cmAndroidCommand.h"')

    rules = source / "Source/cmRulePlaceholderExpander.cxx"
    replace_once(rules, '''    return this->OutputConverter->ConvertToOutputFormat(
      cmSystemTools::GetCMakeCommand(), cmOutputConverter::SHELL);''',
                 '''    return cmAndroidShellCommand(cmSystemTools::GetCMakeCommand(),
      this->OutputConverter->ConvertToOutputFormat(
        cmSystemTools::GetCMakeCommand(), cmOutputConverter::SHELL));''')
    replace_once(rules, '    std::string ret = this->ConvertToOutputForExisting(compilerPath);',
                 '''    std::string ret = cmAndroidShellCommand(
      compilerPath, this->ConvertToOutputForExisting(compilerPath));''')
    replace_once(rules, '''    if (variable.find("_FLAG") == std::string::npos) {
      return this->ConvertToOutputForExisting(mapIt->second);''',
                 '''    if (variable.find("_FLAG") == std::string::npos) {
      auto converted = this->ConvertToOutputForExisting(mapIt->second);
      if (variable == "CMAKE_AR" || variable == "CMAKE_RANLIB" ||
          variable == "CMAKE_LINKER" || variable == "CMAKE_NM" ||
          variable == "CMAKE_STRIP") {
        return cmAndroidShellCommand(mapIt->second, converted);
      }
      return converted;''')

    replace_once(source / "Source/cmGlobalNinjaGenerator.cxx", '''  return lgen->ConvertToOutputFormat(cmSystemTools::GetCMakeCommand(),
                                     cmOutputConverter::SHELL);''',
                 '''  return cmAndroidShellCommand(cmSystemTools::GetCMakeCommand(),
    lgen->ConvertToOutputFormat(cmSystemTools::GetCMakeCommand(),
                                cmOutputConverter::SHELL));''')
    ninja_target = source / "Source/cmNinjaTargetGenerator.cxx"
    for declaration, indent in (("std::string const cmakeCmd", "  "),
                                ("auto const cmakeCmd", "    ")):
        replace_once(ninja_target,
                     f'{indent}{declaration} =\n{indent}  this->ConvertToOutputFormatForShell(cmSystemTools::GetCMakeCommand());',
                     f'{indent}{declaration} = cmAndroidShellCommand(\n'
                     f'{indent}  cmSystemTools::GetCMakeCommand(),\n'
                     f'{indent}  this->ConvertToOutputFormatForShell(cmSystemTools::GetCMakeCommand()));')
    normal_target = source / "Source/cmNinjaNormalTargetGenerator.cxx"
    for indent, count in (("      ", 2), ("          ", 3)):
        replace_once(normal_target,
                     f'{indent}this->GetLocalGenerator()->ConvertToOutputFormat(\n'
                     f'{indent}  cmSystemTools::GetCMakeCommand(), cmOutputConverter::SHELL)',
                     f'{indent}cmAndroidShellCommand(cmSystemTools::GetCMakeCommand(),\n'
                     f'{indent}  this->GetLocalGenerator()->ConvertToOutputFormat(\n'
                     f'{indent}    cmSystemTools::GetCMakeCommand(), cmOutputConverter::SHELL))',
                     expected_count=count)
    replace_once(normal_target, '''            this->GetLocalGenerator()->ConvertToOutputFormat(
              cmSystemTools::GetCMakeCommand(), cmLocalGenerator::SHELL),''',
                 '''            cmAndroidShellCommand(cmSystemTools::GetCMakeCommand(),
              this->GetLocalGenerator()->ConvertToOutputFormat(
                cmSystemTools::GetCMakeCommand(), cmLocalGenerator::SHELL)),''')
    replace_once(source / "Source/cmLocalNinjaGenerator.cxx", '''    cmdLines.push_back(launcher +
                       this->ConvertToOutputFormat(
                         c,
                         gg->IsMultiConfig() ? cmOutputConverter::NINJAMULTI
                                             : cmOutputConverter::SHELL));''',
                 '''    cmdLines.push_back(launcher + cmAndroidShellCommand(c,
                       this->ConvertToOutputFormat(
                         c,
                         gg->IsMultiConfig() ? cmOutputConverter::NINJAMULTI
                                             : cmOutputConverter::SHELL)));''')
    make = source / "Source/cmLocalUnixMakefileGenerator3.cxx"
    replace_once(make, '''    return shellCommand.empty()
      ? this->ConvertToOutputFormat(command, cmOutputConverter::SHELL)
      : shellCommand;''',
                 '''    return shellCommand.empty()
      ? cmAndroidShellCommand(command,
          this->ConvertToOutputFormat(command, cmOutputConverter::SHELL))
      : shellCommand;''')
    replace_once(make, '''        shellCommand =
          this->ConvertToOutputFormat(cmd, cmOutputConverter::SHELL);''',
                 '''        shellCommand = cmAndroidShellCommand(ccg.GetCommand(c),
          this->ConvertToOutputFormat(cmd, cmOutputConverter::SHELL));''')


def prepare_sources(source: Path, patch_exec: bool = True) -> None:
    # Both supported Android ABIs already have 64-bit off_t. Upstream's
    # legacy 32-bit shim is not distributed in CMake's libarchive snapshot.
    for header in ("archive.h", "archive_entry.h"):
        replace_once(source / "Utilities/cmlibarchive/libarchive" / header,
                     '#if defined(__LIBARCHIVE_BUILD) && defined(__ANDROID__)',
                     '#if defined(__LIBARCHIVE_BUILD) && defined(__ANDROID__) && !defined(__LP64__)')

    # TinaIDE is not hosted by Termux. An optional PREFIX header must not make
    # CPack or a native configure fail before an explicit toolchain is loaded.
    replace_once(source / "Modules/CMakeDetermineSystem.cmake",
                 '      if(NOT DEFINED CMAKE_SYSTEM_VERSION)\n'
                 '        set(_ANDROID_API_LEVEL_H $ENV{PREFIX}/include/android/api-level.h)',
                 '      if(NOT DEFINED CMAKE_SYSTEM_VERSION AND\n'
                 '          EXISTS "$ENV{PREFIX}/include/android/api-level.h")\n'
                 '        set(_ANDROID_API_LEVEL_H "$ENV{PREFIX}/include/android/api-level.h")')

    # Reuse the current libuv Linux backend, rather than copying the obsolete
    # source list from CMake 3.28 (linux-core.c, linux-syscalls.c, etc.).
    libuv = source / "Utilities/cmlibuv/CMakeLists.txt"
    replace_once(libuv, 'if(CMAKE_SYSTEM_NAME STREQUAL "Linux")\n  list(APPEND uv_libraries dl rt)',
                 'if(CMAKE_SYSTEM_NAME MATCHES "^(Linux|Android)$")\n'
                 '  list(APPEND uv_libraries dl)\n'
                 '  if(NOT ANDROID)\n    list(APPEND uv_libraries rt)\n  endif()')
    replace_once(source / "Utilities/cmlibuv/src/unix/process.c",
                 '    r = -pthread_setaffinity_np(pthread_self(), sizeof(cpuset), &cpuset);',
                 '#if defined(__ANDROID__)\n'
                 '    r = sched_setaffinity(0, sizeof(cpuset), &cpuset) == 0 ? 0 : -errno;\n'
                 '#else\n'
                 '    r = -pthread_setaffinity_np(pthread_self(), sizeof(cpuset), &cpuset);\n'
                 '#endif')
    # The factory's compiler macro also matches Android, but AppImage sources
    # are only compiled for CMAKE_SYSTEM_NAME=Linux. Keep the two guards aligned.
    factory = source / "Source/CPack/cmCPackGeneratorFactory.cxx"
    replace_once(factory, '#ifdef __linux__\n#  include "cmCPackAppImageGenerator.h"',
                 '#if defined(__linux__) && !defined(__ANDROID__)\n'
                 '#  include "cmCPackAppImageGenerator.h"')
    replace_once(factory, '#ifdef __linux__\n  if (cmCPackAppImageGenerator::CanGenerate()) {',
                 '#if defined(__linux__) && !defined(__ANDROID__)\n'
                 '  if (cmCPackAppImageGenerator::CanGenerate()) {')

    system_tools = source / "Source/cmSystemTools.cxx"
    replace_once(system_tools, '#include "cmSystemTools.h"',
                 '#include "cmSystemTools.h"\n#if defined(__ANDROID__)\n#  include <dlfcn.h>\n#endif')
    replace_once(system_tools, '  std::string exe = FindOwnExecutable(argv0);', '''  std::string exe = FindOwnExecutable(argv0);
#if defined(__ANDROID__)
  // linker64 launches leave /proc/self/exe pointing at the linker. Locate the
  // loaded CMake image so CMAKE_ROOT and recursive invocations stay relocatable.
  Dl_info executableInfo{};
  if (dladdr(reinterpret_cast<void const*>(&cmSystemTools::FindCMakeResources),
             &executableInfo) != 0 && executableInfo.dli_fname) {
    exe = cmSystemTools::CollapseFullPath(executableInfo.dli_fname);
  }
#endif''')

    if patch_exec:
        prepare_shell_commands(source)
        chain = source / "Source/cmUVProcessChain.cxx"
        replace_once(chain, '#include "cmUVProcessChain.h"',
                     '#include "cmUVProcessChain.h"\n#include "cmAndroidCommand.h"')
        replace_once(chain, '''  if (!arguments.empty()) {
    this->Processes.emplace_back();''', '''  if (!arguments.empty()) {
#if defined(__ANDROID__)
    // Cover all process-chain users, including execute_process(), try_compile()
    // and recursive cmake -E commands. Shell scripts keep their interpreters.
    auto const& program = arguments.front();
    if (cmAndroidUseSystemLinker() && !program.empty() &&
        program.front() == '/' &&
        program.compare(0, 8, "/system/") != 0 &&
        program.compare(0, 6, "/apex/") != 0 &&
        program.compare(0, 8, "/vendor/") != 0) {
      std::ifstream executable(program, std::ios::binary);
      char signature[4] = {};
      executable.read(signature, sizeof(signature));
      if (executable.gcount() == sizeof(signature) &&
          signature[0] == '\\x7f' && signature[1] == 'E' &&
          signature[2] == 'L' && signature[3] == 'F') {
        arguments.insert(arguments.begin(), "/system/bin/linker64");
      }
    }
#endif
    this->Processes.emplace_back();''')
