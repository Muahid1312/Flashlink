package com.flashlink.app.transfer

import java.net.*
import javax.net.ssl.SSLException

/** Socket stage errors retain a useful cause without leaking endpoints or secret metadata. */
object ConnectionErrors {
    // Fixed categories only: never display raw TLS records, certificate pins, or endpoints.
    fun tlsReason(error: Throwable?): String {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        val detail = chain.joinToString(" ") { it.message.orEmpty().lowercase(java.util.Locale.ROOT) }
        return when {
            chain.any { it is java.security.cert.CertificateExpiredException } -> "TLS-CERT-EXPIRED"
            chain.any { it is java.security.cert.CertificateNotYetValidException } -> "TLS-CERT-CLOCK"
            detail.contains("fingerprint") || detail.contains("pin mismatch") -> "TLS-PIN-MISMATCH"
            detail.contains("certificate chain") || detail.contains("certificate_required") || detail.contains("no certificate") || detail.contains("empty client certificate") -> "TLS-CERT-CHAIN"
            chain.any { it is java.security.InvalidKeyException || it is java.security.SignatureException || it is java.security.ProviderException } -> "TLS-KEY-SIGN"
            detail.contains("signature") || detail.contains("private key") || detail.contains("incompatible digest") || detail.contains("unsupported digest") || detail.contains("ecdsa") -> "TLS-KEY-SIGN"
            detail.contains("cipher") || detail.contains("protocol_version") || detail.contains("no shared") -> "TLS-NEGOTIATION"
            else -> "TLS-HANDSHAKE"
        }
    }
    fun describe(error: Throwable?, listening: Boolean = false, stage: String? = null): String {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        return when {
            chain.any { it is SSLException || it is java.security.cert.CertificateException || it is java.security.GeneralSecurityException || it is java.security.ProviderException } -> {
                val reason = tlsReason(error)
                val hint = when(reason) {
                    "TLS-CERT-EXPIRED", "TLS-CERT-CLOCK" -> "Check automatic date and time on both phones."
                    "TLS-PIN-MISMATCH" -> "Scan a fresh QR from the intended receiver. Never approve a mismatch."
                    "TLS-KEY-SIGN" -> "This device could not use its TLS signing key. Update both phones and report this code if it persists."
                    else -> "Keep both phones on the same FlashLink version and report this code."
                }
                "Authentication failed [$reason; ${stage ?: "TLS"}]. $hint"
            }
            chain.any { it is BindException } -> "Receiver listener could not start: the address changed or the port is in use. Close the session, refresh Wi-Fi, then tap Start receiving."
            chain.any { it is SocketTimeoutException } -> if(listening) "No sender connected before the invitation expired. Tap Start receiving for a fresh QR." else "Connection timed out. Keep the receiver listening and both phones on the same hotspot/Wi-Fi. Guest or client isolation may block connections."
            chain.any { it is NoRouteToHostException } -> "Phones are not on the same reachable network. Join the receiver's hotspot; disable VPN routing and guest/client isolation if enabled."
            chain.any { it is ConnectException } -> "Connection refused or unreachable. The receiver may not be listening. Tap Start receiving and scan its new QR; check that both phones use the same network."
            chain.any { it is SecurityException } -> error?.message ?: "Connection rejected. Compare codes and approve on the receiver before the invitation expires."
            else -> "Connection failed: ${error?.message ?: "unknown socket error"}. Refresh Wi-Fi status and create a fresh receiver invitation."
        }
    }
}
