package com.wuxianggujun.tinaide.settings.privileged;

// Deliberately not a shell API: callers cannot supply commands, arguments or paths.
interface IChildProcessSettings {
    String readOverride() = 0;
    String relaxAndRead() = 1;
    String clearAndRead() = 2;
    // Shizuku UserService destruction transaction.
    void destroy() = 16777114;
}
