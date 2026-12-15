package com.wuxianggujun.tinaide.ai.data.ai

import me.rerere.common.android.LogEntry
import me.rerere.common.android.Logging
import okhttp3.Interceptor
import okhttp3.Response

class RequestLoggingInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!Logging.isRequestLoggingEnabled()) {
            return chain.proceed(chain.request())
        }

        val request = chain.request()
        val startTime = System.nanoTime()
        // Provider paths, query parameters, headers and bodies can all contain credentials.
        val entry = LogEntry.RequestLog(
            tag = "HTTP",
            url = request.url.redact(),
            method = request.method,
        )
        var responseCode: Int? = null
        var failure: String? = null
        try {
            return chain.proceed(request).also { responseCode = it.code }
        } catch (e: Exception) {
            failure = e.javaClass.simpleName
            throw e
        } finally {
            Logging.logRequest(
                entry.copy(
                    responseCode = responseCode,
                    durationMs = (System.nanoTime() - startTime) / 1_000_000,
                    error = failure,
                )
            )
        }
    }
}
