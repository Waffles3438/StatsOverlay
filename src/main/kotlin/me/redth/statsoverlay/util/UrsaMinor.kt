package me.redth.statsoverlay.util

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.*
import java.util.function.Function
import java.util.zip.GZIPInputStream

object UrsaMinor {
    // Read by several overlay fetch threads at once.
    @Volatile
    private var tokenState: TokenState = None

    private fun getUrl(path: String) = URL("https://api.polyfrost.cc/ursa/v1/hypixel/$path")

    // Only one request logs in at a time; the others wait for its token instead of each
    // sending their own Mojang joinServer, which matters with several overlay fetches at once.
    private val loginLock = Any()

    /**
     * GETs one Hypixel resource through Ursa, such as "player/<uuid>" or "guild/<uuid>"
     * (UUIDs without dashes), and hands the body to [read]. Throws on a non-200 answer.
     */
    @Throws(IOException::class)
    fun <T> fetch(path: String, read: Function<InputStream, T>): T {
        tokenState.token?.let { return request(path, it, read) }
        synchronized(loginLock) {
            tokenState.token?.let { return request(path, it, read) }
            return request(path, null, read)
        }
    }

    private fun <T> request(path: String, token: String?, read: Function<InputStream, T>): T {
        val connection = (getUrl(path).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            useCaches = false
            addRequestProperty("User-Agent", "StatsOverlay :>")
            addRequestProperty("Accept-Encoding", "gzip")
            readTimeout = 5000
            connectTimeout = 5000

            if (token != null) {
                addRequestProperty("x-ursa-token", token)
            } else {
                val requesting = authorizeNewServer()
                addRequestProperty("x-ursa-username", requesting.username)
                addRequestProperty("x-ursa-serverid", requesting.serverId)
                tokenState = requesting

                tokenState = Session(
                    tokenString = getHeaderField("x-ursa-token"),
                    expiry = getHeaderField("x-ursa-expires")
                )
            }
        }
        // Reading to the end and closing (without disconnecting) lets the JDK reuse the connection.
        val stream = connection.inputStream
        val body = if (connection.contentEncoding.equals("gzip", ignoreCase = true)) GZIPInputStream(stream) else stream
        return body.use { read.apply(it) }
    }

    private fun authorizeNewServer(): Requesting {
        val newServerId = UUID.randomUUID().toString()
        val profile = mc.session.profile
        val token = mc.session.accessToken

        mc.sessionService.joinServer(profile, token, newServerId)

        return Requesting(profile.name, newServerId)
    }

    const val FIFTY_FIVE_MINUTES = 55 * 60 * 1000


    private interface TokenState {
        val token: String?
    }

    private object None : TokenState {
        override val token = null
    }

    private class Session(
        private val tokenString: String?,
        expiry: String?
    ) : TokenState {
        private val expiryInMillis = try {
            expiry?.toLong() ?: (System.currentTimeMillis() + FIFTY_FIVE_MINUTES)
        } catch (_: Exception) {
            System.currentTimeMillis() + FIFTY_FIVE_MINUTES
        }

        override val token
            get() = tokenString.takeIf {
                expiryInMillis > System.currentTimeMillis()
            }
    }

    private class Requesting(
        val username: String,
        val serverId: String
    ) : TokenState {
        override val token = null
    }
}
