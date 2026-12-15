package com.example.applechat

import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** 全局主协程作用域，替代 lifecycleScope（避免额外依赖）。带兜底异常处理，防止闪退。 */
val appScope = CoroutineScope(
    Dispatchers.Main + SupervisorJob() + CoroutineExceptionHandler { _, e ->
        Log.e("AppleChat", "未捕获的协程异常", e)
    }
)
