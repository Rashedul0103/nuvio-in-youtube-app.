package app.tubestream.extension.nuvio

import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sandboxed OkHttp bridge backing the JavaScript `fetch()` API for Nuvio local plugins.
 *
 * Security guarantees:
 * - Strict HTTPS-only URLs (checked initially and on every redirect hop).
 * - Blocks loopback, link-local, RFC1918 private IPs, and DNS resolutions to private ranges.
 * - Per-invocation request cap (25), redirect cap (5), and body caps (256 KB req / 2 MB resp).
 * - Header sanitization preventing CRLF injection.
 */
internal class NuvioJsHttpBridge(
    private val maxRequests: Int = MAX_REQUESTS_PER_SCRAPE
) {
    private val requestCount = AtomicInteger(0)

    /**
     * Executes a single HTTP request described by JS `fetch(url, init)` and returns a JSON
     * response envelope `{ ok, status, statusText, url, headers, body }`.
     */
    fun executeFetch(rawUrl: String, optionsJson: String?): String {
        val count = requestCount.incrementAndGet()
        if (count > maxRequests) {
            throw IOException("Plugin exceeded max HTTP requests ($maxRequests).")
        }

        val opts = if (optionsJson.isNullOrBlank()) {
            JSONObject()
        } else {
            runCatching { JSONObject(optionsJson) }.getOrElse { JSONObject() }
        }

        val method = opts.optString("method", "GET").trim().uppercase(Locale.US)
        if (method !in ALLOWED_METHODS) {
            throw IOException("Unsupported HTTP method: $method")
        }

        val rawBody = if (opts.isNull("body")) null else opts.optString("body", "")
        if (rawBody != null && rawBody.toByteArray(StandardCharsets.UTF_8).size > MAX_REQUEST_BODY_BYTES) {
            throw IOException("Request body exceeds safe size limit.")
        }

        val headersMap = sanitizeHeaders(opts.optJSONObject("headers"))
        val contentType = headersMap.entries
            .firstOrNull { it.key.equals("content-type", ignoreCase = true) }
            ?.value

        val bodyObj = when (method) {
            "GET", "HEAD" -> null
            else -> {
                val payload = rawBody.orEmpty()
                val mediaType = (contentType ?: "application/json; charset=utf-8").toMediaTypeOrNull()
                payload.toRequestBody(mediaType)
            }
        }

        var currentUrl = validatePublicHttpsUrl(rawUrl)
            ?: throw IOException("Blocked insecure or private URL in plugin fetch().")
        var currentMethod = method
        var currentBody = bodyObj

        repeat(MAX_REDIRECTS + 1) {
            val reqBuilder = Request.Builder().url(currentUrl)
            var hasUserAgent = false
            for ((k, v) in headersMap) {
                if (k.equals("user-agent", ignoreCase = true)) hasUserAgent = true
                reqBuilder.header(k, v)
            }
            if (!hasUserAgent) {
                reqBuilder.header("User-Agent", DEFAULT_USER_AGENT)
            }
            reqBuilder.method(currentMethod, currentBody)

            sharedHttpClient.newCall(reqBuilder.build()).execute().use { res ->
                if (res.code in REDIRECT_CODES) {
                    val location = res.header("Location").orEmpty()
                    if (location.isBlank()) {
                        return serializeResponse(res, "")
                    }
                    val nextUrl = runCatching {
                        URI(currentUrl).resolve(location).toASCIIString()
                    }.getOrNull()
                    currentUrl = validatePublicHttpsUrl(nextUrl)
                        ?: throw IOException("Blocked redirect to insecure or private URL.")
                    // Standard browser behavior on 303 (or 301/302 for POST) switches to GET.
                    if (res.code == 303 || ((res.code == 301 || res.code == 302) && currentMethod == "POST")) {
                        currentMethod = "GET"
                        currentBody = null
                    }
                } else {
                    val bodyText = if (currentMethod == "HEAD") "" else readBodyWithCap(res)
                    return serializeResponse(res, bodyText)
                }
            }
        }
        throw IOException("Too many redirects in plugin fetch().")
    }

    private fun readBodyWithCap(res: Response): String {
        val body = res.body ?: return ""
        val declared = body.contentLength()
        if (declared > MAX_RESPONSE_BODY_BYTES) {
            throw IOException("Plugin response exceeds safe size limit (2 MB).")
        }
        val out = ByteArrayOutputStream()
        body.byteStream().use { input ->
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_RESPONSE_BODY_BYTES) {
                    throw IOException("Plugin response exceeds safe size limit (2 MB).")
                }
                out.write(buf, 0, n)
            }
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun serializeResponse(res: Response, bodyText: String): String {
        val headersObj = JSONObject()
        val resHeaders = res.headers
        for (i in 0 until resHeaders.size) {
            val name = resHeaders.name(i).lowercase(Locale.US)
            val value = resHeaders.value(i)
            val existing = headersObj.optString(name, "")
            headersObj.put(name, if (existing.isEmpty()) value else "$existing, $value")
        }
        return JSONObject().apply {
            put("ok", res.isSuccessful)
            put("status", res.code)
            put("statusText", res.message.orEmpty())
            put("url", res.request.url.toString())
            put("headers", headersObj)
            put("body", bodyText)
        }.toString()
    }

    companion object {
        private const val MAX_REQUESTS_PER_SCRAPE = 25
        private const val MAX_REDIRECTS = 5
        private const val MAX_REQUEST_BODY_BYTES = 256 * 1024
        private const val MAX_RESPONSE_BODY_BYTES = 2 * 1024 * 1024
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private val ALLOWED_METHODS = setOf("GET", "POST", "HEAD", "PUT", "OPTIONS")
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val BLOCKED_REQ_HEADERS = setOf(
            "host", "content-length", "connection", "transfer-encoding", "keep-alive"
        )

        /**
         * Custom DNS guard preventing SSRF via DNS records or rebinding to private/loopback IPs.
         */
        private val safeDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                if (addresses.isEmpty()) throw UnknownHostException("Empty DNS result for $hostname")
                for (addr in addresses) {
                    if (isDisallowedAddress(addr)) {
                        throw UnknownHostException("Blocked non-public address for $hostname")
                    }
                }
                return addresses
            }
        }

        private val sharedHttpClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(safeDns)
            .build()

        internal fun validatePublicHttpsUrl(raw: String?): String? {
            val candidate = raw?.trim().orEmpty()
            if (candidate.isEmpty() || candidate.contains("\\") || candidate.contains("\u0000")) {
                return null
            }
            val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
            if (scheme != "https") return null
            if (!uri.rawUserInfo.isNullOrEmpty()) return null
            val host = uri.host?.lowercase(Locale.US)?.trimEnd('.').orEmpty()
            if (host.isEmpty()) return null
            if (
                host == "localhost" ||
                host.endsWith(".localhost") ||
                host.endsWith(".local") ||
                host.endsWith(".internal") ||
                host == "metadata.google.internal"
            ) {
                return null
            }
            // Reject raw numeric/IPv6 loopback or private literals immediately.
            val literal = host.removeSurrounding("[", "]")
            if (looksLikeIpLiteral(literal)) {
                val parsed = runCatching { InetAddress.getByName(literal) }.getOrNull() ?: return null
                if (isDisallowedAddress(parsed)) return null
            } else if (!host.contains(".")) {
                return null
            }
            return uri.toASCIIString()
        }

        private fun looksLikeIpLiteral(host: String): Boolean {
            if (host.contains(":")) return true
            return host.all { it.isDigit() || it == '.' }
        }

        private fun isDisallowedAddress(addr: InetAddress): Boolean {
            if (
                addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
            ) {
                return true
            }
            return when (addr) {
                is Inet4Address -> {
                    val b = addr.address
                    val o0 = b[0].toInt() and 0xFF
                    val o1 = b[1].toInt() and 0xFF
                    // 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 169.254.0.0/16 (link-local/metadata)
                    o0 == 0 || (o0 == 100 && o1 in 64..127) || (o0 == 169 && o1 == 254)
                }
                is Inet6Address -> {
                    val b = addr.address
                    val first = b[0].toInt() and 0xFF
                    // Unique local addresses fc00::/7
                    (first and 0xFE) == 0xFC
                }
                else -> true
            }
        }

        private fun sanitizeHeaders(raw: JSONObject?): Map<String, String> {
            if (raw == null) return emptyMap()
            val out = LinkedHashMap<String, String>()
            val keys = raw.keys()
            var count = 0
            while (keys.hasNext() && count < 32) {
                val rawKey = keys.next()
                val key = rawKey.replace(Regex("[\\r\\n\\u0000]"), "").trim()
                if (key.isEmpty() || key.lowercase(Locale.US) in BLOCKED_REQ_HEADERS) continue
                val value = raw.optString(rawKey, "")
                    .replace(Regex("[\\r\\n\\u0000]"), "")
                    .take(2048)
                out[key] = value
                count++
            }
            return out
        }
    }
}
