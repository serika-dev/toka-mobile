package dev.serika.toka

import dev.serika.toka.data.KeyPin
import dev.serika.toka.data.Seal
import dev.serika.toka.data.json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

/** Against keys and messages made by SerikaCord's own code (tests/fixtures in the website). */
class SealTest {
    private val fx = json.parseToJsonElement(javaClass.getResource("/serikacord-e2ee.json")!!.readText()).jsonObject
    private fun at(vararg path: String): JsonElement = path.fold(fx as JsonElement) { e, k -> e.jsonObject.getValue(k) }
    private fun s(vararg path: String) = at(*path).jsonPrimitive.content
    private fun pair(pub: String, jwk: JsonElement) = Seal.Pair(Seal.b64(Base64.getUrlDecoder().decode(jwk.jsonObject.getValue("d").jsonPrimitive.content)), pub)

    private val me = s("me")
    private val peer = s("peer")
    private val channel = s("channel")
    private val myDevice = Seal.Device(s("keys", "meDevice", "id"), pair(s("keys", "meDevice", "ecdhPub"), at("keys", "meDevice", "ecdhJwk")), pair(s("keys", "meDevice", "signPub"), at("keys", "meDevice", "signJwk")), s("keys", "meDevice", "sig"))
    private val myBackup = pair(s("keys", "meBackup", "pub"), at("keys", "meBackup", "jwk"))
    private val sent = at("serikacordEnvelope", "envelope")

    @Test fun framesAreTheSame() {
        val input = at("frame", "input").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(s("frame", "hex"), Seal.frame(*input.toTypedArray()).joinToString("") { "%02x".format(it) })
    }

    @Test fun thePinOpensSerikaCordsBackup() {
        val keys = Seal.pinKeys(s("pin"), me, s("pinKat", "salt"), s("pinKat", "iterations").toInt())
        assertEquals(s("pinKat", "verifier"), Seal.b64(keys.verifier))
        val open = Seal.openBundle(keys, s("pinBundle", "secret"), me, s("pinBundle", "identityPub"), s("pinBundle", "bundle"))
        assertEquals(s("keys", "meIdentity", "pub"), open.identity.pub)
        assertEquals(s("keys", "meBackup", "pub"), open.backup.pub)
        assertThrows(Seal.Bad::class.java) { Seal.openBundle(keys, Seal.b64(ByteArray(32)), me, s("pinBundle", "identityPub"), s("pinBundle", "bundle")) }
        val wrong = Seal.pinKeys("482914", me, s("pinKat", "salt"), 600_000)
        assertThrows(Seal.Bad::class.java) { Seal.openBundle(wrong, s("pinBundle", "secret"), me, s("pinBundle", "identityPub"), s("pinBundle", "bundle")) }
        keys.wipe()
        assertTrue(keys.verifier.all { it == 0.toByte() })
    }

    @Test fun devicesAreVouchedFor() {
        val theirs = json.decodeFromJsonElement<Seal.PublicDevice>(at("keys", "peerDevice"))
        assertTrue(Seal.verifyDevice(s("keys", "peerIdentity", "pub"), peer, theirs))
        assertFalse(Seal.verifyDevice(s("keys", "meIdentity", "pub"), peer, theirs))
        assertFalse(Seal.verifyDevice(s("keys", "peerIdentity", "pub"), me, theirs))
        assertTrue(Seal.verifyBackupKey(s("keys", "peerIdentity", "pub"), peer, s("keys", "peerBackup", "pub"), s("keys", "peerBackupSig")))
        val made = Seal.newDevice(pair(s("keys", "meIdentity", "pub"), at("keys", "meIdentity", "jwk")), me)
        assertTrue(Seal.verifyDevice(s("keys", "meIdentity", "pub"), me, Seal.PublicDevice(made.id, made.ecdh.pub, made.sign.pub, made.sig)))
    }

    @Test fun aSerikaCordMessageOpens() {
        val e = Seal.envelope(sent)!!
        for ((id, key) in listOf(myDevice.id to myDevice.ecdh, Seal.backupId(me) to myBackup)) assertEquals(s("serikacordEnvelope", "payload", "content"), Seal.open(e, channel, peer, id, key).content)
        assertTrue(Seal.signedBy(e, channel, s("keys", "peerDevice", "signPub")))
        assertFalse(Seal.signedBy(e, channel, myDevice.sign.pub))
        val other = "11111111-2222-3333-4444-555555555556"
        assertFalse(Seal.signedBy(e, other, s("keys", "peerDevice", "signPub")))
        assertThrows(Seal.Bad::class.java) { Seal.open(e, other, peer, myDevice.id, myDevice.ecdh) }
        assertThrows(Seal.Bad::class.java) { Seal.open(e, channel, me, myDevice.id, myDevice.ecdh) }
        assertEquals("no_key", assertThrows(Seal.Bad::class.java) { Seal.open(e, channel, peer, "A".repeat(22), myDevice.ecdh) }.code)
    }

    @Test fun whatIsChangedOrOddIsRefused() {
        val o = sent.jsonObject
        assertNull(Seal.envelope(JsonObject(o + ("extra" to JsonPrimitive(1)))))
        assertNull(Seal.envelope(JsonObject(o - "cm")))
        assertNull(Seal.envelope(JsonPrimitive("x")))
        assertNull(Seal.envelope(JsonObject(o + ("epk" to JsonPrimitive(Seal.b64(ByteArray(64)))))))
        val ct = Seal.unb64(o.getValue("ct").jsonPrimitive.content).also { it[0] = (it[0].toInt() xor 1).toByte() }
        val e = Seal.envelope(JsonObject(o + ("ct" to JsonPrimitive(Seal.b64(ct)))))!!
        assertEquals("commitment", assertThrows(Seal.Bad::class.java) { Seal.open(e, channel, peer, myDevice.id, myDevice.ecdh) }.code)
        // A point that isn't on the curve.
        val off = Seal.PublicDevice(myDevice.id, Seal.b64(byteArrayOf(4) + ByteArray(64) { 7 }), myDevice.sign.pub, myDevice.sig)
        assertFalse(Seal.verifyDevice(off.ecdhPub, me, off))
    }

    /** The website's tests open what this writes (tests/e2ee-apps.test.ts), so SerikaCord can too. */
    @Test fun whatIsSentOpensForEveryone() {
        val to = listOf(
            Seal.Recipient(s("keys", "peerDevice", "id"), s("keys", "peerDevice", "ecdhPub")), Seal.Recipient(Seal.backupId(peer), s("keys", "peerBackup", "pub")),
            Seal.Recipient(myDevice.id, myDevice.ecdh.pub), Seal.Recipient(Seal.backupId(me), myBackup.pub),
        )
        val made = Seal.seal("from Android 👋 \"quoted\"\n<:miku:1>", channel, me, myDevice, to, now = 1_800_000_000_000)
        val e = Seal.envelope(made)
        assertNotNull(e)
        assertTrue(Seal.signedBy(e!!, channel, myDevice.sign.pub))
        val theirs = pair(s("keys", "peerDevice", "ecdhPub"), at("keys", "peerDevice", "ecdhJwk"))
        assertEquals("from Android 👋 \"quoted\"\n<:miku:1>", Seal.open(e, channel, me, to[0].id, theirs).content)
        System.getenv("TOKA_SEAL_OUT")?.let { File(it).writeText(made.toString()) }
        // Every number the maths can produce fits, also with leading zeros.
        repeat(300) {
            val k = Seal.newPair()
            assertEquals(65, Seal.unb64(k.pub).size)
            assertEquals(32, Seal.unb64(k.d).size)
        }
        repeat(60) { val x = Seal.seal("n$it", channel, me, myDevice, to.take(1)); assertTrue(Seal.signedBy(Seal.envelope(x)!!, channel, myDevice.sign.pub)) }
    }

    @Test fun aNewKeyIsKeptNextToTheOldOne() {
        assertEquals(KeyPin("b", listOf("a", "b")), KeyPin("a", pending = "b").accept("b"))
        assertArrayEquals(byteArrayOf(1, 2), Seal.unb64(Seal.b64(byteArrayOf(1, 2))))
        assertThrows(Seal.Bad::class.java) { Seal.unb64("AQI") }
    }
}
