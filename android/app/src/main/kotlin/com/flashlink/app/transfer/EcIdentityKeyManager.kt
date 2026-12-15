package com.flashlink.app.transfer

import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/** Select the existing EC signing identity for socket and engine TLS providers.
 * Composite EC_EC describes an EC key signed by EC; RSA/EC_RSA do not match
 * our self-signed ECDSA certificate. A null or unknown alias never exposes a key.
 * Issuer lists are hints here: these sessions use explicit certificate pins.
 */
internal class EcIdentityKeyManager(
    private val alias: String,
    private val certificate: X509Certificate,
    private val privateKey: PrivateKey
): X509ExtendedKeyManager() {
    init {
        require(certificate.publicKey.algorithm.equals("EC",true))
        require(privateKey.algorithm.equals("EC",true))
    }
    private fun supports(type: String?) = type in setOf("EC","EC_EC","ECDSA")
    private fun select(types: Array<out String>?) = if(types?.any { supports(it) } == true) alias else null
    override fun getClientAliases(type: String?, issuers: Array<Principal>?): Array<String>? =
        if(supports(type)) arrayOf(alias) else null
    override fun getServerAliases(type: String?, issuers: Array<Principal>?): Array<String>? =
        if(supports(type)) arrayOf(alias) else null
    override fun chooseClientAlias(types: Array<out String>?, issuers: Array<Principal>?, socket: Socket?): String? = select(types)
    override fun chooseServerAlias(type: String?, issuers: Array<Principal>?, socket: Socket?): String? = if(supports(type)) alias else null
    override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<Principal>?, engine: SSLEngine?): String? = select(types)
    override fun chooseEngineServerAlias(type: String?, issuers: Array<Principal>?, engine: SSLEngine?): String? = if(supports(type)) alias else null
    override fun getCertificateChain(selected: String?): Array<X509Certificate>? = if(selected == alias) arrayOf(certificate) else null
    override fun getPrivateKey(selected: String?): PrivateKey? = if(selected == alias) privateKey else null
}
