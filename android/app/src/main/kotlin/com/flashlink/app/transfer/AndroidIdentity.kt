package com.flashlink.app.transfer

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.*
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.*
import javax.security.auth.x500.X500Principal

class AndroidIdentity(context: Context) {
    private val preferences = context.getSharedPreferences("flashlink-pairing",Context.MODE_PRIVATE)
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    // AndroidKeyStore authorizations are immutable. Do not reuse the v1 key:
    // Conscrypt signs precomputed digests and the old key did not authorize that.
    // Retain the old alias and ledger; a new certificate requires fresh pairing.
    private val alias = "flashlink-tls-identity-v2"
    private val peerPreference = "approved-peer-v2"
    init {
        if(!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_NONE,KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA384,KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(X500Principal("CN=FlashLink ${Protocol.id()}"))
                    .setCertificateSerialNumber(BigInteger(128,SecureRandom()).abs().add(BigInteger.ONE))
                    .setCertificateNotBefore(Date(System.currentTimeMillis()-86_400_000L))
                    .setCertificateNotAfter(Date(System.currentTimeMillis()+10L*365*86_400_000L)).build())
            }.generateKeyPair()
        }
    }
    val fingerprint: String get() = SecureTransport.fingerprint(store.getCertificate(alias) as X509Certificate)
    val peer: String? get() = preferences.getString(peerPreference,null)
    fun approve(value: String) {
        val pin = SecureTransport.normalize(value)
        require(pin != fingerprint) { "Enter the OTHER phone's fingerprint" }
        check(preferences.edit().putString(peerPreference,pin).commit()) { "Could not save pairing approval" }
    }
    fun forget() { check(preferences.edit().remove(peerPreference).remove("approved-peer").commit()) }
    fun tls(confirmedPeer: String? = peer, pairing: Boolean = false): SSLContext {
        check(pairing || confirmedPeer != null) { "Compare and approve the receiver fingerprint first" }
        val certificate = store.getCertificate(alias) as X509Certificate
        val privateKey = store.getKey(alias,null) as PrivateKey
        // Exercise the actual Android private key before opening any TLS socket.
        // Desktop PKCS12 tests cannot establish AndroidKeyStore signing permissions.
        SecureTransport.verifyIdentitySigning(privateKey,certificate)
        val manager = EcIdentityKeyManager(alias,certificate,privateKey)
        return if(pairing) SecureTransport.pairingContext(arrayOf(manager)) else SecureTransport.context(arrayOf(manager),confirmedPeer!!)
    }
}
