package com.wuxianggujun.tinaide.core.debug.di

import com.wuxianggujun.tinaide.core.debug.BreakpointStore
import org.koin.dsl.module

val debugModule = module {
    // A workspace ViewModel owns its store, including the debugger and all editor panes.
    factory { BreakpointStore() }
}
