package com.flymero.mifimanager.data.api

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/** Inspect the final response, after Digest has had a chance to handle a 401 challenge. */
class RouterResponseInterceptor(private val auth: DigestAuthInterceptor) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val sessionVersion = auth.sessionVersion()
        val response = chain.proceed(request)
        if (request.url.host != "192.168.1.1" || !request.url.encodedPath.endsWith("/xml_action.cgi")) return response
        val body = response.peekBody(1024 * 1024).string()
        if (response.code == 401 || response.code == 403 || RouterProtocol.isAuthenticationFailure(body)) {
            response.close()
            auth.handleAuthenticationFailure(sessionVersion)
            throw RouterAuthenticationException()
        }
        if (response.isSuccessful && request.url.queryParameter("method") == "get" &&
            !RouterProtocol.hasExpectedReadFields(request.url.queryParameter("file").orEmpty(), body)) {
            response.close()
            throw IOException("路由器返回的配置不完整，请刷新后重试")
        }
        return response
    }
}
