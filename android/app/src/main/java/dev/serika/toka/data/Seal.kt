package dev.serika.toka.data

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * SerikaCord's end-to-end encryption, version 1: the same steps as src/lib/e2ee/core on the website, which is
 * SerikaCord's own code. Nothing here is made up for Toka; SealTest checks it against messages SerikaCord made.
 * Only the platform's own cryptography is used: P-256, AES-256-GCM, HKDF, PBKDF2 and SHA-256.
 */
object Seal {
    /** Something that doesn't check out; `code` says which step, as on the website. */
    class Bad(val code: String) : Exception(code)

    private const val DEVICE = "serika-e2ee-device-v1"
    private const val BACKUP_KEY = "serika-e2ee-backup-key-v1"
    private const val MESSAGE = "serika-e2ee-msg-v1"
    private const val WRAP = "serika-e2ee-wrap-v1"
    private const val SIG = "serika-e2ee-sig-v1"
    private const val FILE = "serika-e2ee-file-v1"
    private const val NOTIFY = "serika-e2ee-notify-v1"
    private const val STATE = "serika-e2ee-conv-state-v1"
    const val MAX_RECIPIENTS = 128
    private const val MAX_PAYLOAD = 32 * 1024
    private const val SKEW = 10 * 60_000L

    private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    private val UUID = Regex(UUID_PATTERN, RegexOption.IGNORE_CASE)
    private val DEVICE_ID = Regex("[A-Za-z0-9_-]{22}")
    private val RECIPIENT = Regex("(?:[A-Za-z0-9_-]{22}|backup:$UUID_PATTERN)", RegexOption.IGNORE_CASE)
    private val B64 = Regex("(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?")

    fun isUuid(s: String?) = s != null && UUID.matches(s)
    private fun check(ok: Boolean, code: String = "malformed") { if (!ok) throw Bad(code) }

    /* ------------------------------------------------------------- bytes */

    private val random = SecureRandom()
    private fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
    fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
    fun unb64(s: String?, size: Int? = null): ByteArray {
        check(s != null && B64.matches(s))
        return Base64.getDecoder().decode(s).also { check(size == null || it.size == size) }
    }

    /** Each part with its length in front, so two different inputs never look the same. */
    fun frame(vararg parts: Any): ByteArray {
        val all = parts.map { if (it is String) it.encodeToByteArray() else it as ByteArray }
        val out = java.nio.ByteBuffer.allocate(all.sumOf { 4 + it.size })
        for (p in all) out.putInt(p.size).put(p)
        return out.array()
    }

    private fun sha256(vararg parts: ByteArray) = MessageDigest.getInstance("SHA-256").run { parts.forEach(::update); digest() }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(info)
        return mac.doFinal(byteArrayOf(1))
    }

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, aad: ByteArray, data: ByteArray, from: Int = 0): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(aad)
            doFinal(data, from, data.size - from)
        }

    /* -------------------------------------------------------------- keys */

    private val curve: ECParameterSpec = AlgorithmParameters.getInstance("EC").run { init(ECGenParameterSpec("secp256r1")); getParameterSpec(ECParameterSpec::class.java) }

    private fun pad(n: BigInteger) = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }

    /** A public key as SerikaCord writes it: base64 of 0x04, x and y. */
    private fun raw(pub: String) = unb64(pub, 65).also { check(it[0] == 4.toByte()) }

    private fun publicKey(pub: String): ECPublicKey {
        val b = raw(pub)
        val x = BigInteger(1, b.copyOfRange(1, 33))
        val y = BigInteger(1, b.copyOfRange(33, 65))
        // Not every provider looks whether the point is on the curve.
        val p = (curve.curve.field as ECFieldFp).p
        check(x < p && y < p && (y * y - (x * x * x + curve.curve.a * x + curve.curve.b)).mod(p).signum() == 0)
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve)) as ECPublicKey
    }

    private fun privateKey(d: String) = KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, unb64(d, 32)), curve)) as ECPrivateKey

    /** Both halves in base64: `d` is the private one. */
    @Serializable
    data class Pair(val d: String, val pub: String) {
        override fun toString() = "Pair($pub)"
    }

    fun newPair(): Pair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"), random)
        val k = generateKeyPair()
        val w = (k.public as ECPublicKey).w
        Pair(b64(pad((k.private as ECPrivateKey).s)), b64(byteArrayOf(4) + pad(w.affineX) + pad(w.affineY)))
    }

    /** A private key as it's in a PIN backup. */
    private fun fromJwk(e: JsonElement?): Pair {
        val o = e as? JsonObject ?: throw Bad("malformed")
        check(o.str("kty") == "EC" && o.str("crv") == "P-256")
        fun part(name: String) = runCatching { Base64.getUrlDecoder().decode(o.str(name)!!) }.getOrNull()?.takeIf { it.size == 32 } ?: throw Bad("malformed")
        val pair = Pair(b64(part("d")), b64(byteArrayOf(4) + part("x") + part("y")))
        // The two halves have to belong together.
        val probe = byteArrayOf(1, 2, 3)
        check(verify(pair.pub, sign(pair.d, probe), probe))
        return pair
    }

    private fun agree(d: String, pub: String): ByteArray = KeyAgreement.getInstance("ECDH").run { init(privateKey(d)); doPhase(publicKey(pub), true); generateSecret() }.let { if (it.size < 32) ByteArray(32 - it.size) + it else it }

    /** Signatures travel as r and s, 32 bytes each; Java speaks DER. */
    private fun sign(d: String, data: ByteArray): ByteArray {
        val der = Signature.getInstance("SHA256withECDSA").run { initSign(privateKey(d), random); update(data); sign() }
        val r = 4
        val rLen = der[3].toInt()
        val sLen = der[r + rLen + 1].toInt()
        return pad(BigInteger(1, der.copyOfRange(r, r + rLen))) + pad(BigInteger(1, der.copyOfRange(r + rLen + 2, r + rLen + 2 + sLen)))
    }

    private fun verify(pub: String, sig: ByteArray, data: ByteArray): Boolean = runCatching {
        check(sig.size == 64)
        fun int(b: ByteArray) = BigInteger(1, b).toByteArray().let { byteArrayOf(2, it.size.toByte()) + it }
        val body = int(sig.copyOfRange(0, 32)) + int(sig.copyOfRange(32, 64))
        Signature.getInstance("SHA256withECDSA").run { initVerify(publicKey(pub)); update(data); verify(byteArrayOf(0x30, body.size.toByte()) + body) }
    }.getOrDefault(false)

    private fun verify(pub: String, sig: String?, data: () -> ByteArray) = runCatching { verify(pub, unb64(sig, 64), data()) }.getOrDefault(false)

    /* ----------------------------------------------------------- devices */

    @Serializable
    data class PublicDevice(val id: String = "", val ecdhPub: String = "", val signPub: String = "", val sig: String = "", val revokedAt: String? = null)

    @Serializable
    data class NotifyKey(val id: String = "", val deviceId: String = "", val ecdhPub: String = "", val sig: String = "")

    @Serializable
    data class Device(val id: String, val ecdh: Pair, val sign: Pair, val sig: String)

    private fun uid(user: String) = user.lowercase().also { check(isUuid(it)) }
    private fun deviceBytes(user: String, id: String, ecdhPub: String, signPub: String): ByteArray {
        check(DEVICE_ID.matches(id))
        return frame(DEVICE, uid(user), id, raw(ecdhPub), raw(signPub))
    }

    /** Keys for this phone, vouched for by the account's identity key. */
    fun newDevice(identity: Pair, user: String): Device {
        val id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes(16))
        val (ecdh, sign) = newPair() to newPair()
        return Device(id, ecdh, sign, b64(sign(identity.d, deviceBytes(user, id, ecdh.pub, sign.pub))))
    }

    fun verifyDevice(identityPub: String, user: String, d: PublicDevice) = verify(identityPub, d.sig) { deviceBytes(user, d.id, d.ecdhPub, d.signPub) }
    fun verifyBackupKey(identityPub: String, user: String, backupPub: String, sig: String?) = verify(identityPub, sig) { frame(BACKUP_KEY, uid(user), raw(backupPub)) }

    /** The keys with which phones show encrypted notifications: at most one per device, signed by it. */
    fun notifyRecipients(user: String, keys: List<NotifyKey>, devices: Map<String, String>): List<Recipient> {
        val seen = HashSet<String>()
        return keys.filter { k ->
            DEVICE_ID.matches(k.id) && k.id !in devices && k.deviceId in devices && k.id !in seen && k.deviceId !in seen &&
                verify(devices.getValue(k.deviceId), k.sig) { frame(NOTIFY, uid(user), k.deviceId, k.id, raw(k.ecdhPub)) } && seen.add(k.id) && seen.add(k.deviceId)
        }.take(10).map { Recipient(it.id, it.ecdhPub) }
    }

    /* --------------------------------------------------------------- PIN */

    class PinKeys(val verifier: ByteArray, internal val wrap: ByteArray) {
        fun wipe() { verifier.fill(0); wrap.fill(0) }
    }

    private val ZERO = ByteArray(32)

    /** Slow on purpose. Only the verifier is sent; the PIN and the other key stay here. */
    fun pinKeys(pin: String, user: String, salt: String, iterations: Int): PinKeys {
        check(Regex("[0-9]{6}").matches(pin) && iterations in 600_000..5_000_000)
        val spec = PBEKeySpec("$pin:${uid(user)}".toCharArray(), unb64(salt, 16), iterations, 256)
        val master = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return PinKeys(hkdf(master, ZERO, frame("serika-e2ee-pin-verifier-v1", uid(user))), hkdf(master, ZERO, frame("serika-e2ee-pin-wrap-v1", uid(user)))).also { master.fill(0) }
    }

    class Secrets(val identity: Pair, val backup: Pair)

    fun openBundle(keys: PinKeys, secret: String, user: String, identityPub: String, bundle: String): Secrets {
        val ikm = keys.wrap + unb64(secret, 32)
        val box = unb64(bundle)
        check(box.size >= 30)
        val plain = try {
            gcm(Cipher.DECRYPT_MODE, hkdf(ikm, ZERO, frame("serika-e2ee-pin-v1", uid(user))), box.copyOf(12), frame("serika-e2ee-pin-bundle-v1", uid(user), raw(identityPub)), box, 12)
        } catch (_: Exception) {
            throw Bad("pin")
        } finally {
            ikm.fill(0)
        }
        val o = json.parseToJsonElement(plain.decodeToString()) as? JsonObject ?: throw Bad("malformed")
        plain.fill(0)
        check((o["v"] as? JsonPrimitive)?.longOrNull == 1L)
        val identity = fromJwk(o["identity"])
        check(identity.pub == identityPub, "pin")
        return Secrets(identity, fromJwk(o["backup"]))
    }

    /* ---------------------------------------------------------- messages */

    /** Who can open a message: a device, or `backup:<user id>`. */
    data class Recipient(val id: String, val pub: String)

    fun backupId(user: String) = "backup:${user.lowercase()}"

    class Wrapped(val r: String, val iv: ByteArray, val k: ByteArray)
    class Envelope(val sd: String, val epk: String, val iv: ByteArray, val ct: ByteArray, val cm: ByteArray, val sig: String, val keys: List<Wrapped>)

    data class File(val id: String, val url: String, val name: String, val type: String, val size: Long, val key: String, val iv: String, val sha256: String)

    /** What's inside. `mid` is on edits: the message it belongs to. */
    data class Payload(val content: String, val files: List<File> = emptyList(), val sticker: String? = null, val replyTo: String? = null, val replyText: String? = null, val mid: String? = null)

    private fun JsonObject.str(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    /** Null when it isn't exactly an envelope. */
    fun envelope(e: JsonElement?): Envelope? = runCatching {
        val o = e as JsonObject
        check(o.keys == setOf("v", "sd", "epk", "iv", "ct", "cm", "sig", "keys") && (o["v"] as JsonPrimitive).longOrNull == 1L)
        val seen = HashSet<String>()
        val keys = (o["keys"] as JsonArray).map { raw ->
            val k = raw as JsonObject
            check(k.keys == setOf("r", "iv", "k"))
            val id = k.str("r")!!.let { if (it.startsWith("backup:")) it.lowercase() else it }
            check(RECIPIENT.matches(id) && seen.add(id))
            Wrapped(id, unb64(k.str("iv"), 12), unb64(k.str("k"), 48))
        }
        check(keys.size in 1..MAX_RECIPIENTS)
        val sd = o.str("sd")!!
        check(DEVICE_ID.matches(sd))
        raw(o.str("epk")!!)
        unb64(o.str("sig"), 64)
        val ct = unb64(o.str("ct"))
        check(ct.size in 18..MAX_PAYLOAD + 16)
        Envelope(sd, o.str("epk")!!, unb64(o.str("iv"), 12), ct, unb64(o.str("cm"), 32), o.str("sig")!!, keys)
    }.getOrNull()

    private fun aad(channel: String, sender: String, device: String) = frame(MESSAGE, uid(channel), uid(sender), device)
    private fun signed(channel: String, sd: String, iv: ByteArray, ct: ByteArray, cm: ByteArray, epk: String) = frame(SIG, uid(channel), sd, iv, ct, cm, raw(epk))
    private fun wrapKey(shared: ByteArray, salt: ByteArray, id: String, epk: String) = hkdf(shared, salt, frame(WRAP, id, raw(epk)))

    /** Opens it with one of our keys, and makes sure it was written for this chat, by this person, on that device. */
    fun open(e: Envelope, channel: String, sender: String, id: String, key: Pair): Payload {
        val entry = e.keys.find { it.r == id } ?: throw Bad("no_key")
        val k = try {
            gcm(Cipher.DECRYPT_MODE, wrapKey(agree(key.d, e.epk), e.iv, id, e.epk), entry.iv, frame(WRAP, id), entry.k)
        } catch (_: Exception) {
            throw Bad("unwrap")
        }
        check(MessageDigest.isEqual(sha256(k, e.ct), e.cm), "commitment")
        val plain = try {
            gcm(Cipher.DECRYPT_MODE, k, e.iv, aad(channel, sender, e.sd), e.ct)
        } catch (_: Exception) {
            throw Bad("decrypt")
        }
        return try {
            payload(json.parseToJsonElement(plain.decodeToString(throwOnInvalidSequence = true)) as JsonObject)
        } catch (_: Exception) {
            throw Bad("payload")
        }
    }

    fun signedBy(e: Envelope, channel: String, signPub: String) = verify(signPub, e.sig) { signed(channel, e.sd, e.iv, e.ct, e.cm, e.epk) }

    private fun payload(o: JsonObject): Payload {
        check((o["v"] as? JsonPrimitive)?.longOrNull == 1L && ((o["ts"] as? JsonPrimitive)?.longOrNull ?: -1) >= 0)
        val content = o.str("content")!!
        check(content.length <= 4000)
        val files = (o["attachments"] as? JsonArray).orEmpty().map {
            val a = it as JsonObject
            unb64(a.str("key"), 32); unb64(a.str("iv"), 12); unb64(a.str("sha256"), 32)
            val url = a.str("url")!!
            check(url.startsWith("https://") || url.startsWith("http://"))
            File(a.str("id")!!, url, a.str("name")!!.take(255), a.str("type")!!.take(255), (a["size"] as JsonPrimitive).longOrNull ?: 0, a.str("key")!!, a.str("iv")!!, a.str("sha256")!!)
        }
        check(files.size <= 10)
        val reply = o["replyPreview"] as? JsonObject
        val sticker = (o["sticker"] as? JsonObject)?.str("name")?.take(100)
        check(content.isNotEmpty() || files.isNotEmpty() || sticker != null)
        return Payload(content, files, sticker, reply?.str("id"), reply?.str("content")?.take(200), o.str("mid")?.lowercase())
    }

    /** A new message for everyone in [to], signed by this phone. */
    fun seal(content: String, channel: String, sender: String, device: Device, to: List<Recipient>, now: Long = System.currentTimeMillis()): JsonObject {
        check(content.isNotEmpty() && content.length <= 4000)
        val people = to.distinctBy { it.id }
        check(people.size in 1..MAX_RECIPIENTS && people.all { RECIPIENT.matches(it.id) })
        val plain = buildJsonObject { put("v", 1); put("content", content); put("ts", now) }.toString().encodeToByteArray()
        val (k, iv) = bytes(32) to bytes(12)
        val ct = gcm(Cipher.ENCRYPT_MODE, k, iv, aad(channel, sender, device.id), plain)
        val once = newPair()
        val cm = sha256(k, ct)
        val keys = buildJsonArray {
            for (p in people) {
                val wrapIv = bytes(12)
                val box = gcm(Cipher.ENCRYPT_MODE, wrapKey(agree(once.d, p.pub), iv, p.id, once.pub), wrapIv, frame(WRAP, p.id), k)
                add(buildJsonObject { put("r", p.id); put("iv", b64(wrapIv)); put("k", b64(box)) })
            }
        }
        k.fill(0)
        return buildJsonObject {
            put("v", 1); put("sd", device.id); put("epk", once.pub); put("iv", b64(iv)); put("ct", b64(ct)); put("cm", b64(cm))
            put("sig", b64(sign(device.sign.d, signed(channel, device.id, iv, ct, cm, once.pub))))
            put("keys", keys)
        }
    }

    /* ------------------------------------------------------------- files */

    private val MAGIC = byteArrayOf(0x53, 0x52, 0x4b, 0x45, 0x32, 0x45, 0x45, 0x01)

    fun openFile(blob: ByteArray, f: File): ByteArray {
        check(blob.size >= MAGIC.size + 16 && blob.copyOf(MAGIC.size).contentEquals(MAGIC))
        val plain = try {
            gcm(Cipher.DECRYPT_MODE, unb64(f.key, 32), unb64(f.iv, 12), frame(FILE), blob, MAGIC.size)
        } catch (_: Exception) {
            throw Bad("attachment")
        }
        check(MessageDigest.isEqual(sha256(plain), unb64(f.sha256, 32)), "attachment_hash")
        return plain
    }

    /** What an opened file is called on this phone: nothing about what it is. */
    fun name(f: File) = sha256(f.url.encodeToByteArray(), f.sha256.encodeToByteArray()).take(16).joinToString("") { "%02x".format(it) }

    /* -------------------------------------------------- turning it off */

    /** A member's signed word that a chat isn't encrypted any more. The server alone can't say so. */
    class Off(val channel: String, val kind: String, val members: List<String>?, val user: String, val device: String, val ts: Long, private val sig: String) {
        fun signedBy(signPub: String) = verify(signPub, sig) { frame(STATE, channel, kind, members?.get(0).orEmpty(), members?.get(1).orEmpty(), user, device, "off", ts.toString()) }

        /** Whether it's for this chat, by someone in it, and newer than the last time we saw it encrypted. */
        fun fits(channelId: String, pair: List<String>?, people: List<String>, revokedAt: Long?, now: Long, seenEncryptedAt: Long?, consumed: Long?) =
            channel == channelId.lowercase() && kind == (if (pair != null) "dm" else "group_dm") && members == pair?.map(String::lowercase)?.sorted() &&
                people.any { it.lowercase() == user } && (revokedAt == null || ts <= revokedAt + 60_000) && ts <= now + SKEW &&
                (seenEncryptedAt == null || ts >= seenEncryptedAt - SKEW) && (consumed == null || ts > consumed)
    }

    fun off(e: JsonElement?): Off? = runCatching {
        val o = e as JsonObject
        check((o["v"] as JsonPrimitive).longOrNull == 1L && o.str("state") == "off")
        val kind = o.str("kind")!!
        val user = uid(o.str("userId")!!)
        val members = (o["members"] as? JsonArray)?.map { (it as JsonPrimitive).content }
        if (kind == "dm") check(members!!.size == 2 && members.all { isUuid(it) && it == it.lowercase() } && members[0] < members[1] && user in members) else check(kind == "group_dm" && members == null)
        check(DEVICE_ID.matches(o.str("deviceId")!!))
        unb64(o.str("sig"), 64)
        Off(uid(o.str("channelId")!!), kind, members, user, o.str("deviceId")!!, (o["ts"] as JsonPrimitive).longOrNull!!.also { check(it > 0) }, o.str("sig")!!)
    }.getOrNull()
}

/** What we know of someone's identity key: trusted the first time it's seen, and asked about when it changes. */
@Serializable
data class KeyPin(val key: String, val seen: List<String> = listOf(key), val pending: String? = null) {
    fun accept(next: String) = KeyPin(next, (seen + key + next).distinct())
}
