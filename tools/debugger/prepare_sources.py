"""Apply the Android app-private ELF launcher adaptation before building LLDB."""
from pathlib import Path


def prepare_sources(source: Path) -> None:
    patch_launcher(source)
    patch_android_credentials(source)
    patch_linker_symbols(source)
    patch_linker_mappings(source)
    patch_pipe_prompt(source)


def patch_android_credentials(source: Path) -> None:
    """Android app children inherit a seccomp filter that rejects setgid."""
    path = source / "lldb/source/Host/posix/ProcessLauncherPosixFork.cpp"
    text = path.read_text(encoding="utf-8")
    if "TINAIDE_LLDB_ANDROID_CREDENTIALS" in text:
        return
    before = """    // Do not inherit setgid powers.
    if (setgid(getgid()) != 0)
      ExitWithError(error_fd, "setgid");"""
    after = """    // Do not inherit setgid powers.
#if defined(__ANDROID__)
    // TINAIDE_LLDB_ANDROID_CREDENTIALS: zygote's app seccomp policy kills
    // setgid, even when it would leave the GID unchanged. App-owned PIEs
    // have no setgid powers; reject a mismatched effective GID explicitly.
    if (getgid() != getegid()) {
      errno = EPERM;
      ExitWithError(error_fd, "unexpected effective gid");
    }
#else
    if (setgid(getgid()) != 0)
      ExitWithError(error_fd, "setgid");
#endif"""
    if text.count(before) != 1:
        raise ValueError("Unexpected LLDB child credential reset source")
    path.write_text(text.replace(before, after, 1), encoding="utf-8", newline="\n")


def patch_linker_mappings(source: Path) -> None:
    """Rebase from the actual ELF mapping even when linker private symbols are stripped."""
    directory = source / "lldb/source/Plugins/DynamicLoader/POSIX-DYLD"
    header = directory / "DynamicLoaderPOSIXDYLD.h"
    text = header.read_text(encoding="utf-8")
    if "RebaseAndroidExecutable" not in text:
        text = text.replace("  bool m_android_linker_launch = false;",
                            "  bool m_android_linker_launch = false;\n  void RebaseAndroidExecutable();", 1)
        header.write_text(text, encoding="utf-8", newline="\n")
    path = directory / "DynamicLoaderPOSIXDYLD.cpp"
    text = path.read_text(encoding="utf-8")
    if "void DynamicLoaderPOSIXDYLD::RebaseAndroidExecutable" in text:
        return
    helper = """void DynamicLoaderPOSIXDYLD::RebaseAndroidExecutable() {
#if defined(__ANDROID__)
  if (!m_android_linker_launch || m_load_offset != LLDB_INVALID_ADDRESS)
    return;
  ModuleSP executable = GetTargetExecutable();
  ObjectFile *object = executable ? executable->GetObjectFile() : nullptr;
  Address file_base = object ? object->GetBaseAddress() : Address();
  if (!file_base.IsValid())
    return;
  MemoryRegionInfos regions;
  if (m_process->GetMemoryRegions(regions).Fail())
    return;
  const std::string executable_path = executable->GetFileSpec().GetPath();
  for (const MemoryRegionInfo &region : regions) {
    if (region.GetName().IsEmpty() ||
        FileSpec(region.GetName().GetCString()).GetFilename() !=
            executable->GetFileSpec().GetFilename() ||
        !llvm::sys::fs::equivalent(executable_path, region.GetName().GetCString()))
      continue;
    const addr_t base = region.GetRange().GetRangeBase();
    char magic[4];
    Status error;
    if (m_process->ReadMemory(base, magic, sizeof(magic), error) != sizeof(magic) ||
        std::memcmp(magic, "\\177ELF", sizeof(magic)) != 0)
      continue;
    // Resolve the real executable before reading its DT_DEBUG entry. This also
    // works on production devices without the linker's private r_debug symbol.
    m_load_offset = base - file_base.GetFileAddress();
    UpdateLoadedSections(executable, LLDB_INVALID_ADDRESS, m_load_offset, true);
    ModuleList modules;
    modules.Append(executable);
    m_process->GetTarget().ModulesDidLoad(modules);
    return;
  }
#endif
}

"""
    text = text.replace("void DynamicLoaderPOSIXDYLD::RefreshModules() {",
                        helper + "void DynamicLoaderPOSIXDYLD::RefreshModules() {\n  RebaseAndroidExecutable();", 1)
    text = text.replace("void DynamicLoaderPOSIXDYLD::LoadAllCurrentModules() {",
                        "void DynamicLoaderPOSIXDYLD::LoadAllCurrentModules() {\n  RebaseAndroidExecutable();", 1)
    old = """  if (m_android_linker_launch && executable) {
    Status error;
    addr_t bias = m_process->ReadPointerFromMemory(
        m_rendezvous.GetLinkMapAddress(), error);
    if (error.Success()) {
      m_load_offset = bias;
      UpdateLoadedSections(executable, m_rendezvous.GetLinkMapAddress(),
                           bias, true);
      ModuleList modules;
      modules.Append(executable);
      m_process->GetTarget().ModulesDidLoad(modules);
    }
  }
"""
    if text.count(old) != 2:
        raise ValueError("Unexpected LLDB main module rebasing source")
    text = text.replace(old, "")
    text = text.replace('#include <cstdlib>', '#include <cstdlib>\n#include <cstring>\n#include "llvm/Support/FileSystem.h"', 1)
    path.write_text(text, encoding="utf-8", newline="\n")


def patch_pipe_prompt(source: Path) -> None:
    path = source / "lldb/source/Core/IOHandler.cpp"
    text = path.read_text(encoding="utf-8")
    if "TINAIDE_LLDB_PIPE_MODE" in text:
        return
    before = """bool IOHandler::GetIsInteractive() {
  return GetInputFileSP() ? GetInputFileSP()->GetIsInteractive() : false;
}"""
    after = """bool IOHandler::GetIsInteractive() {
#if defined(__ANDROID__)
  // The App uses pipes and a unique prompt as its command completion marker.
  // Keep command prompts without a terminal; do not change inferior stdio or
  // sourced-command handlers, and leave ordinary CLI use unchanged.
  const char *pipe_mode = std::getenv("TINAIDE_LLDB_PIPE_MODE");
  if (GetType() == Type::CommandInterpreter && pipe_mode &&
      pipe_mode[0] == '1' && pipe_mode[1] == '\\0')
    return true;
#endif
  return GetInputFileSP() ? GetInputFileSP()->GetIsInteractive() : false;
}"""
    if text.count(before) != 1:
        raise ValueError("Unexpected LLDB input handler source")
    text = text.replace(before, after, 1)
    text = text.replace('#include "lldb/Core/IOHandler.h"',
                        '#include "lldb/Core/IOHandler.h"\n#include <cstdlib>', 1)
    path.write_text(text, encoding="utf-8", newline="\n")


def patch_launcher(source: Path) -> None:
    path = source / "lldb/source/Host/posix/ProcessLauncherPosixFork.cpp"
    text = path.read_text(encoding="utf-8")
    marker = "TINAIDE_LLDB_LINKER64"
    if marker in text:
        return
    declaration = "  const char **argv;\n"
    if text.count(declaration) != 1:
        raise ValueError(f"Unexpected LLDB launcher declarations: {path}")
    text = text.replace(declaration, declaration + "  std::vector<std::string> android_argv;\n"
                        "  std::vector<const char *> android_argv_ptrs;\n", 1)
    original = "      envp(info.GetEnvironment().getEnvp()), actions(MakeForkActions(info)) {}"
    replacement = """      envp(info.GetEnvironment().getEnvp()), actions(MakeForkActions(info)) {
#if defined(__ANDROID__)
  // Construct before fork: neither allocation nor getenv belongs in ChildFunc.
  // Android 10+ disallows direct exec of app-private files. Both lldb-server
  // and the inferior are PIE ELF binaries; keep symbols pointed at the original
  // file while the system linker maps it into the traced process.
  const char *enabled = ::getenv("TINAIDE_LLDB_LINKER64");
  if (enabled && std::strcmp(enabled, "1") == 0 &&
      executable.compare(0, 6, "/data/") == 0) {
    android_argv.emplace_back("/system/bin/linker64");
    android_argv.push_back(executable);
    for (size_t i = 1; argv && argv[i]; ++i)
      android_argv.emplace_back(argv[i]);
    for (const auto &argument : android_argv)
      android_argv_ptrs.push_back(argument.c_str());
    android_argv_ptrs.push_back(nullptr);
    executable = android_argv.front();
    argv = android_argv_ptrs.data();
  }
#endif
}"""
    if text.count(original) != 1:
        raise ValueError(f"Unexpected LLDB launcher constructor: {path}")
    text = text.replace(original, replacement, 1)
    text = text.replace("#include <climits>", "#include <climits>\n#include <cstdlib>\n#include <cstring>", 1)
    path.write_text(text, encoding="utf-8", newline="\n")


def patch_linker_symbols(source: Path) -> None:
    """The kernel's auxv describes linker64 until Android maps the real PIE."""
    directory = source / "lldb/source/Plugins/DynamicLoader/POSIX-DYLD"
    header = directory / "DynamicLoaderPOSIXDYLD.h"
    text = header.read_text(encoding="utf-8")
    if "m_android_linker_launch" not in text:
        text = text.replace("protected:\n", "protected:\n  bool m_android_linker_launch = false;\n", 1)
        header.write_text(text, encoding="utf-8", newline="\n")

    path = directory / "DynamicLoaderPOSIXDYLD.cpp"
    text = path.read_text(encoding="utf-8")
    if "TINAIDE_LLDB_LINKER_SYMBOLS" not in text:
        before = "  executable = GetTargetExecutable();\n  load_offset = ComputeLoadOffset();"
        after = """  executable = GetTargetExecutable();
#if defined(__ANDROID__)
  // TINAIDE_LLDB_LINKER_SYMBOLS: direct linker execution leaves AT_ENTRY and
  // AT_BASE describing linker64, not the app-private executable. Load linker
  // symbols first; the rendezvous callback will rebase the actual executable.
  const char *enabled = std::getenv("TINAIDE_LLDB_LINKER64");
  if (enabled && llvm::StringRef(enabled) == "1" &&
      m_auxv->GetAuxValue(AuxVector::AUXV_AT_BASE).value_or(1) == 0) {
    const addr_t entry = GetEntryPoint();
    MemoryRegionInfo info;
    if (entry != LLDB_INVALID_ADDRESS &&
        m_process->GetMemoryRegionInfo(entry, info).Success() &&
        !info.GetName().IsEmpty()) {
      FileSpec file(info.GetName().GetCString());
      if (file.GetFilename().GetStringRef() == "linker64") {
        Target &target = m_process->GetTarget();
        ModuleSpec spec(file, target.GetArchitecture());
        if (ModuleSP interpreter = target.GetOrCreateModule(spec, false)) {
          ObjectFile *object = interpreter->GetObjectFile();
          Address file_entry = object ? object->GetEntryPointAddress() : Address();
          if (file_entry.IsValid()) {
            m_interpreter_base = entry - file_entry.GetFileAddress();
            m_interpreter_module = interpreter;
            m_android_linker_launch = true;
            UpdateLoadedSections(interpreter, LLDB_INVALID_ADDRESS,
                                 m_interpreter_base, true);
            ModuleList modules;
            modules.Append(interpreter);
            target.ModulesDidLoad(modules);
            SetRendezvousBreakpoint();
            return;
          }
        }
      }
    }
  }
#endif
  load_offset = ComputeLoadOffset();"""
        if text.count(before) != 1:
            raise ValueError("Unexpected LLDB DidLaunch source")
        text = text.replace(before, after, 1)
        before = """  ModuleSP executable = GetTargetExecutable();
  SetLoadedModule(executable, m_rendezvous.GetLinkMapAddress());"""
        after = """  ModuleSP executable = GetTargetExecutable();
  SetLoadedModule(executable, m_rendezvous.GetLinkMapAddress());
  if (m_android_linker_launch && executable) {
    Status error;
    addr_t bias = m_process->ReadPointerFromMemory(
        m_rendezvous.GetLinkMapAddress(), error);
    if (error.Success()) {
      m_load_offset = bias;
      UpdateLoadedSections(executable, m_rendezvous.GetLinkMapAddress(),
                           bias, true);
      ModuleList modules;
      modules.Append(executable);
      m_process->GetTarget().ModulesDidLoad(modules);
    }
  }"""
        # RefreshModules and LoadAllCurrentModules both need the real main PIE.
        if text.count(before) != 2:
            raise ValueError("Unexpected LLDB rendezvous module loading source")
        text = text.replace(before, after)
        text = text.replace('#include "DynamicLoaderPOSIXDYLD.h"',
                            '#include "DynamicLoaderPOSIXDYLD.h"\n#include <cstdlib>', 1)
        path.write_text(text, encoding="utf-8", newline="\n")

    path = directory / "DYLDRendezvous.cpp"
    text = path.read_text(encoding="utf-8")
    if "TINAIDE_LLDB_LINKER_SYMBOLS" not in text:
        before = """  // Try to get it from our process.  This might be a remote process and might"""
        after = """#if defined(__ANDROID__)
  // TINAIDE_LLDB_LINKER_SYMBOLS: the main PIE is not rebased on the first
  // linker notification. Android exposes its r_debug in the linker symtab.
  const char *enabled = std::getenv("TINAIDE_LLDB_LINKER64");
  if (enabled && llvm::StringRef(enabled) == "1") {
    Target &target = m_process->GetTarget();
    for (const ModuleSP &module : target.GetImages().Modules()) {
      if (module->GetFileSpec().GetFilename().GetStringRef() != "linker64")
        continue;
      const Symbol *symbol = module->FindFirstSymbolWithNameAndType(
          ConstString("__dl__r_debug"));
      if (!symbol)
        symbol = module->FindFirstSymbolWithNameAndType(ConstString("_r_debug"));
      if (symbol) {
        addr_t address = symbol->GetAddress().GetLoadAddress(&target);
        if (address != LLDB_INVALID_ADDRESS)
          return address;
      }
    }
  }
#endif
  // Try to get it from our process.  This might be a remote process and might"""
        if text.count(before) != 1:
            raise ValueError("Unexpected LLDB rendezvous lookup source")
        text = text.replace(before, after, 1)
        text = text.replace('#include "DYLDRendezvous.h"', '#include "DYLDRendezvous.h"\n#include <cstdlib>', 1)
        path.write_text(text, encoding="utf-8", newline="\n")
