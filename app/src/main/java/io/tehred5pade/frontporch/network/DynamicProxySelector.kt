package io.tehred5pade.frontporch.network

import java.io.IOException
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

data class ProxyConfig(
    val enabled: Boolean = false,
    val type: Proxy.Type = Proxy.Type.SOCKS, // SOCKS (SOCKS5) or HTTP
    val host: String = "",
    val port: Int = 1080,
    val username: String = "",
    val password: String = ""
)

class DynamicProxySelector : ProxySelector() {

    @Volatile
    var activeConfig: ProxyConfig = ProxyConfig()
        set(value) {
            field = value
            if (value.enabled && value.username.isNotBlank()) {
                Authenticator.setDefault(object : Authenticator() {
                    override fun getPasswordAuthentication(): PasswordAuthentication? {
                        return if (requestingHost.equals(value.host, ignoreCase = true) ||
                            requestingPort == value.port
                        ) {
                            PasswordAuthentication(value.username, value.password.toCharArray())
                        } else {
                            null
                        }
                    }
                })
            }
        }

    override fun select(uri: URI?): List<Proxy> {
        val cfg = activeConfig
        if (!cfg.enabled || cfg.host.isBlank() || cfg.port !in 1..65535) {
            return listOf(Proxy.NO_PROXY)
        }
        return listOf(Proxy(cfg.type, InetSocketAddress(cfg.host, cfg.port)))
    }

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        // Optionally fall back to NO_PROXY or rotate to a secondary proxy host here
    }
}
