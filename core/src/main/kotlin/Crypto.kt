package app.blacktree.sima.core

import org.bouncycastle.math.ec.rfc8032.Ed25519
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * An Ed25519 key that lives for one incident.
 *
 * A fresh key per incident means that two messages from the same phone cannot be tied together,
 * while still proving that a cancellation comes from whoever sent the original.
 */
class IncidentKey private constructor(val seed: ByteArray) {
    val publicKey: ByteArray = ByteArray(32).also { Ed25519.generatePublicKey(seed, 0, it, 0) }

    fun sign(data: ByteArray): ByteArray =
        ByteArray(64).also { Ed25519.sign(seed, 0, data, 0, data.size, it, 0) }

    companion object {
        fun generate(random: SecureRandom = SecureRandom()) =
            IncidentKey(ByteArray(32).also(random::nextBytes))

        fun fromSeed(seed: ByteArray): IncidentKey {
            require(seed.size == 32)
            return IncidentKey(seed.copyOf())
        }
    }
}

internal object Crypto {
    fun verify(publicKey: ByteArray, data: ByteArray, length: Int, signature: ByteArray, sigOffset: Int): Boolean =
        try {
            Ed25519.verify(signature, sigOffset, publicKey, 0, data, 0, length)
        } catch (_: RuntimeException) {
            false
        }

    fun id(raw: ByteArray): MessageId {
        val hash = MessageDigest.getInstance("SHA-256").digest(raw)
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (hash[i].toLong() and 0xff)
        return MessageId(v)
    }
}
