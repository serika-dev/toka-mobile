package dev.serika.toka.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Encrypted SerikaCord chats in the app, the way the website has them (src/lib/e2ee/client.ts): this phone is one
 * more SerikaCord device of the account. The 6-digit PIN is stretched here and opens the account's keys, which stay
 * on the phone. Toka's server only passes on public keys, sealed messages and what SerikaCord's PIN check needs.
 */
@Stable
class E2ee(private val store: Store) {
    enum class Phase { Checking, Off, NotSetUp, NoPin, PinReset, Locked, Ready, Error }

    /** Which chat is open: a person's id, or a group's channel. What the server says is held against it. */
    data class Chat(val kind: String, val id: String) {
        val key get() = "$kind:${id.lowercase()}"
    }

    var phase by mutableStateOf(Phase.Checking)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var triesLeft by mutableStateOf<Int?>(null)
        private set
    /** After wrong PINs: not before this moment. */
    var waitUntil by mutableLongStateOf(0L)
        private set

    @Serializable
    private data class Seen(val at: Long? = null, val offAt: Long? = null, val consumed: Long? = null)

    /** Everything that's kept, in one file that only this phone can read. */
    @Serializable
    private data class Kept(val user: String, val identity: Seal.Pair? = null, val backup: Seal.Pair? = null, val device: Seal.Device? = null, val pins: Map<String, KeyPin> = emptyMap(), val chats: Map<String, Seen> = emptyMap())

    private val vault = Vault(store.context)
    private var kept: Kept? = null
    private var user: String? = null
    private var wrong = 0
    private var starting: Job? = null

    /** Goes up when the keys go: work from before that must not write anything. */
    private var round = 0

    private suspend fun save(next: Kept) {
        kept = next
        // Written as it is by then, so an older version can't land on top of a newer one.
        withContext(Dispatchers.IO) { vault.write { kept?.let { json.encodeToString(it) } } }
    }

    /* ------------------------------------------------------------ starting */

    @Serializable
    private data class Status(val enabled: Boolean = false, val identity: Identity? = null, val device: Active? = null, val pin: Pin = Pin()) {
        @Serializable data class Identity(val identityPub: String = "", val backupPub: String = "")
        @Serializable data class Active(val id: String = "", val active: Boolean = false)
        @Serializable data class Pin(val available: Boolean = false, val set: Boolean = false, val attemptsLeft: Int? = null, val lockedAt: String? = null)
    }

    /** Safe to call often. [me] is the viewer's SerikaCord id. */
    fun start(me: String, again: Boolean = false) {
        if (!Seal.isUuid(me)) return
        val id = me.lowercase()
        if (user != id) {
            reset()
            user = id
        } else if (starting?.isActive == true || (!again && phase != Phase.Checking && phase != Phase.Error)) return
        starting = store.scope.launch {
            val mine = round
            if (phase != Phase.Ready) phase = Phase.Checking
            try {
                begin(id, mine)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine == round) { problem = e.friendly("Encryption could not start"); phase = Phase.Error }
            }
        }
    }

    fun again() { user?.let { start(it, again = true) } }

    private suspend fun begin(id: String, mine: Int) {
        val old = kept ?: withContext(Dispatchers.IO) { vault.read()?.let { runCatching { json.decodeFromString<Kept>(it) }.getOrNull() } }?.takeIf { it.user == id }
        if (mine != round) return
        // What's known about chats counts from the first moment.
        if (kept == null) kept = old
        val status = store.api.get<Status>("/api/e2ee/status" + (old?.device?.let { "?device=${enc(it.id)}" } ?: ""))
        if (mine != round) return
        val server = status.identity
        when {
            !status.enabled -> phase = Phase.Off
            server == null -> { withContext(Dispatchers.IO) { vault.clear() }; kept = null; phase = Phase.NotSetUp }
            old?.identity != null && old.backup != null && old.identity.pub == server.identityPub && old.backup.pub == server.backupPub -> {
                kept = old
                // Taken off the account's devices elsewhere: be a new one.
                if (old.device == null || status.device?.active != true) register(old, mine)
                if (mine == round) phase = Phase.Ready
            }
            else -> {
                // Keys from before a reset, or none at all. Whom we know and which chats were encrypted stays.
                kept = Kept(id, pins = old?.pins.orEmpty(), chats = old?.chats.orEmpty())
                triesLeft = status.pin.attemptsLeft
                phase = when {
                    status.pin.available && status.pin.set -> Phase.Locked
                    status.pin.available && status.pin.lockedAt != null -> Phase.PinReset
                    else -> Phase.NoPin
                }
            }
        }
    }

    private suspend fun register(k: Kept, mine: Int) {
        val device = withContext(Dispatchers.Default) { Seal.newDevice(k.identity!!, k.user) }
        store.api.post("/api/e2ee/devices", "id" to device.id, "ecdhPub" to device.ecdh.pub, "signPub" to device.sign.pub, "sig" to device.sig, "name" to "Toka app (Android)")
        if (mine == round) save((kept ?: k).copy(device = device))
    }

    /* ------------------------------------------------------------- the PIN */

    @Serializable private data class PinInfo(val salt: String = "", val iterations: Int = 0)
    @Serializable private data class Unlocked(val secret: String = "", val bundle: String = "", val identityPub: String = "")

    /** Null when it worked, or what to tell. */
    suspend fun unlock(pin: String): String? {
        val id = user ?: return "Messages aren’t loaded yet."
        if (System.currentTimeMillis() < waitUntil) return "Wait a moment before trying again."
        val mine = round
        var keys: Seal.PinKeys? = null
        try {
            val info = store.api.get<PinInfo>("/api/e2ee/pin")
            keys = withContext(Dispatchers.Default) { Seal.pinKeys(pin, id, info.salt, info.iterations) }
            val r = store.api.send<Unlocked>("POST", "/api/e2ee/pin/unlock", "verifier" to Seal.b64(keys.verifier))
            val open = withContext(Dispatchers.Default) { Seal.openBundle(keys, r.secret, id, r.identityPub, r.bundle) }
            val now = store.api.get<Status>("/api/e2ee/status").identity
            if (now == null || open.identity.pub != now.identityPub || open.backup.pub != now.backupPub) return "This PIN backup doesn’t match your current keys. Reset encryption in SerikaCord to start over."
            if (mine != round) return null
            val next = (kept ?: Kept(id)).copy(identity = open.identity, backup = open.backup)
            save(next)
            register(next, mine)
            if (mine != round) return null
            wrong = 0
            triesLeft = null
            waitUntil = 0
            forgetKeys()
            phase = Phase.Ready
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Seal.Bad) {
            return "Your PIN backup couldn’t be opened. Check it in SerikaCord."
        } catch (e: ApiException) {
            val left = (e.data?.get("attemptsLeft") as? JsonPrimitive)?.intOrNull
            return when {
                e.code == "e2ee_pin_wrong" -> {
                    wrong++
                    triesLeft = left
                    if (wrong >= 2) waitUntil = System.currentTimeMillis() + (listOf(5, 15, 30).getOrNull(wrong - 2) ?: 60) * 1000L
                    if (left == null) "Wrong PIN." else "Wrong PIN. $left ${if (left == 1) "try" else "tries"} left."
                }
                e.status == 410 -> { phase = Phase.PinReset; "Too many wrong PINs: your PIN backup was reset. Set a new PIN in SerikaCord." }
                e.status == 404 -> "Your account has no PIN backup. Set one in SerikaCord."
                e.status == 429 -> "Too many tries. Wait a minute and try again."
                e.status == 503 -> "SerikaCord can’t check PINs right now. Try again later."
                else -> "Couldn’t unlock right now. Try again."
            }
        } catch (e: Exception) {
            return e.friendly("Couldn’t unlock right now. Try again.")
        } finally {
            keys?.wipe()
        }
    }

    /** Forget the keys on this phone and take it off the account's devices. */
    suspend fun lock() {
        val (id, device) = user to kept?.device?.id
        forget()
        if (device != null) runCatching { store.api.call("DELETE", "/api/e2ee/devices/${enc(device)}", null) }
        if (id != null) start(id)
    }

    /** Signing out: for this phone alone, while calls still work. */
    suspend fun revoke() {
        kept?.device?.id?.let { runCatching { store.api.call("DELETE", "/api/e2ee/devices/${enc(it)}", null) } }
    }

    fun forget() {
        reset()
        vault.clear()
        File(store.context.cacheDir, "opened").deleteRecursively()
    }

    private fun reset() {
        round++
        starting?.cancel()
        starting = null
        kept = null
        user = null
        wrong = 0
        triesLeft = null
        waitUntil = 0
        problem = null
        forgetKeys()
        sent.clear()
        phase = Phase.Checking
    }

    /* ------------------------------------------------------- others' keys */

    @Serializable
    private data class Bundle(
        val userId: String = "", val identityPub: String? = null, val backupPub: String? = null, val backupSig: String? = null,
        val devices: List<Seal.PublicDevice> = emptyList(), val revokedDevices: List<Seal.PublicDevice> = emptyList(), val notifyKeys: List<Seal.NotifyKey> = emptyList(),
    )
    @Serializable private data class ChannelBundles(val channelId: String = "", val e2ee: Boolean = false, val version: String? = null, val members: List<Bundle> = emptyList())
    @Serializable private data class UserBundle(val keys: Bundle = Bundle())

    private class Signer(val pub: String, val revokedAt: Long?, val trusted: Boolean)
    private class Member(val id: String, val self: Boolean, val changed: Boolean, val pending: String?, val to: List<Seal.Recipient>, val notify: List<Seal.Recipient>, val signers: Map<String, Signer>)
    private class Members(val at: Long, val version: String?, val people: List<Member>)

    private val channels = HashMap<String, Members>()
    private val people = HashMap<String, Pair<Long, Member>>()
    private val asking = Mutex()

    private fun forgetKeys() {
        channels.clear()
        people.clear()
        opened.clear()
    }

    private suspend fun member(b: Bundle): Member {
        val id = b.userId.lowercase()
        if (!Seal.isUuid(id)) throw Seal.Bad("malformed")
        val k = kept ?: throw Seal.Bad("locked")
        val self = id == k.user
        var pin = k.pins[id]
        var current: String? = null
        var pending: String? = null
        if (self) current = k.identity?.pub
        else if (b.identityPub != null) {
            when {
                pin == null -> { pin = KeyPin(b.identityPub); current = b.identityPub }
                pin.key == b.identityPub -> { pin = pin.copy(pending = null); current = pin.key }
                // Somebody else could be behind a new key: nothing goes to it until the viewer says so.
                else -> { pin = pin.copy(pending = b.identityPub); pending = b.identityPub }
            }
            if (k.pins[id] != pin) save(k.copy(pins = k.pins + (id to pin)))
        }
        val trusted = if (self) listOfNotNull(current) else pin?.seen.orEmpty()
        return withContext(Dispatchers.Default) {
            val signers = HashMap<String, Signer>()
            val to = ArrayList<Seal.Recipient>()
            val active = HashMap<String, String>()
            for (d in b.devices + b.revokedDevices) {
                signers[d.id] = Signer(d.signPub, d.revokedAt?.let(::parseTime), trusted.any { Seal.verifyDevice(it, id, d) })
                if (d.revokedAt == null && current != null && Seal.verifyDevice(current, id, d)) { to += Seal.Recipient(d.id, d.ecdhPub); active[d.id] = d.signPub }
            }
            val notify = Seal.notifyRecipients(id, b.notifyKeys, active)
            if (current != null && b.backupPub != null && Seal.verifyBackupKey(current, id, b.backupPub, b.backupSig)) to += Seal.Recipient(Seal.backupId(id), b.backupPub)
            val mine = kept?.device
            if (self && mine != null) {
                if (to.none { it.id == mine.id }) to += Seal.Recipient(mine.id, mine.ecdh.pub)
                signers.putIfAbsent(mine.id, Signer(mine.sign.pub, null, true))
            }
            Member(id, self, pending != null, pending, to, notify, signers)
        }
    }

    private suspend fun members(channel: String, fresh: Boolean = false): Members = asking.withLock {
        val id = channel.lowercase()
        channels[id]?.takeIf { !fresh && System.currentTimeMillis() - it.at < FRESH }?.let { return it }
        val mine = round
        val r = store.api.get<ChannelBundles>("/api/e2ee/channels/${enc(id)}/keys")
        if (r.members.distinctBy { it.userId.lowercase() }.size != r.members.size) throw Seal.Bad("malformed")
        Members(System.currentTimeMillis(), r.version, r.members.map { member(it) }).also { if (mine == round) channels[id] = it }
    }

    private suspend fun person(id: String): Member {
        people[id]?.takeIf { System.currentTimeMillis() - it.first < FRESH }?.let { return it.second }
        val b = store.api.get<UserBundle>("/api/e2ee/users/${enc(id)}/keys").keys
        if (b.userId.lowercase() != id) throw Seal.Bad("malformed")
        return member(b).also { people[id] = System.currentTimeMillis() to it }
    }

    /** People whose security code changed, with the new key. Sending waits until it's accepted. */
    suspend fun changed(channel: String): Map<String, String> =
        if (phase != Phase.Ready) emptyMap() else quiet { members(channel).people.filter { it.changed }.associate { it.id to it.pending!! } } ?: emptyMap()

    suspend fun accept(codes: Map<String, String>) {
        val k = kept ?: return
        save(k.copy(pins = k.pins + codes.mapValues { (id, key) -> k.pins[id]?.accept(key) ?: KeyPin(key) }))
        forgetKeys()
    }

    /** A chat with one person has exactly the viewer and them. */
    private fun fits(m: Members, chat: Chat): Boolean = m.people.size == 2 && m.people.map { it.id }.toSet() == setOf(user, chat.id.lowercase()) && user != chat.id.lowercase()

    private suspend fun <T> quiet(run: suspend () -> T): T? = try {
        run()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /* ------------------------------------------------------------- reading */

    /** A message once it has been looked at: what's in it, or why it stays closed. */
    class Opened(val payload: Seal.Payload?, val why: String? = null) {
        /** Not an answer yet, only no connection. */
        val later get() = why?.startsWith("Couldn’t check") == true
    }

    private val opened = LinkedHashMap<String, Opened>()
    /** What this phone sent, by signature, so it shows without opening it again. */
    private val sent = LinkedHashMap<String, String>()

    /** The text of our own message, when this is the server giving it back. */
    fun mine(envelope: JsonElement?): String? = ((envelope as? JsonObject)?.get("sig") as? JsonPrimitive)?.contentOrNull?.let(sent::get)

    suspend fun open(m: Message, channel: String, chat: Chat): Opened {
        val e = withContext(Dispatchers.Default) { Seal.envelope(m.envelope) }
        val sender = m.authorId?.lowercase()
        if (e == null || !Seal.isUuid(sender) || !Seal.isUuid(channel)) return Opened(null, "Couldn’t read this encrypted message")
        // The server can't show a message from another chat here.
        val bound = if (chat.kind == "group") chat.id.equals(channel, true) else fits(quiet { members(channel) } ?: return Opened(null, "Couldn’t check this message. Try again later."), chat)
        if (!bound || (m.channelId.isNotEmpty() && !m.channelId.equals(channel, true))) return Opened(null, "This message belongs to another conversation")
        val key = "$channel:${m.id}:${e.sig}"
        opened[key]?.let { return it }
        val mine = round
        val result = try {
            read(e, m, channel, sender!!)
        } catch (bad: Seal.Bad) {
            Opened(null, when (bad.code) {
                "no_key" -> "This message wasn’t encrypted for your keys"
                "commitment" -> "Couldn’t verify this message"
                else -> "Couldn’t decrypt this message"
            })
        }
        // Being offline for a moment isn't an answer to keep.
        if (mine == round && !result.later) {
            if (opened.size > 3000) opened.remove(opened.keys.first())
            opened[key] = result
        }
        return result
    }

    private suspend fun read(e: Seal.Envelope, m: Message, channel: String, sender: String): Opened {
        val k = kept ?: throw Seal.Bad("locked")
        val payload = withContext(Dispatchers.Default) {
            val mine = listOfNotNull(k.device?.let { it.id to it.ecdh }, k.backup?.let { Seal.backupId(k.user) to it }).filter { (id) -> e.keys.any { it.r == id } }
            var bad: Seal.Bad? = null
            mine.firstNotNullOfOrNull { (id, pair) -> try { Seal.open(e, channel, sender, id, pair) } catch (b: Seal.Bad) { bad = b; if (b.code == "unwrap") null else throw b } } ?: throw bad ?: Seal.Bad("no_key")
        }
        if (payload.mid != null && payload.mid != m.id.lowercase()) return Opened(null, "This edit doesn’t belong to this message")
        fun find(all: Members?) = all?.people?.find { it.id == sender }?.signers?.get(e.sd)
        // A device from after we last looked, or somebody who has left the group.
        val known = quiet { members(channel) }
        val signer = find(known) ?: find(quiet { members(channel, fresh = true) }) ?: quiet { person(sender) }?.signers?.get(e.sd)
            ?: return Opened(null, if (known == null) "Couldn’t check this message. Try again later." else "Sent from a device you haven’t verified")
        if (!signer.trusted) return Opened(null, "Sent from a device you haven’t verified")
        if (!withContext(Dispatchers.Default) { Seal.signedBy(e, channel, signer.pub) }) return Opened(null, "Couldn’t verify who sent this message")
        if (signer.revokedAt != null && parseTime(m.createdAt) > signer.revokedAt + 60_000) return Opened(null, "Sent from a removed device")
        return Opened(payload)
    }

    /** The file itself, checked against what the sender signed. */
    suspend fun file(f: Seal.File): ByteArray {
        val blob = store.api.bytes("/api/e2ee/blob?url=${enc(f.url)}")
        return withContext(Dispatchers.Default) { Seal.openFile(blob, f) }
    }

    /* ------------------------------------------------------------- sending */

    class Sealed(val envelope: JsonObject, val version: String?)

    /** Only for the people the viewer opened this chat with, whoever else the server lists. [shown] are a group's members on screen. */
    suspend fun seal(text: String, channel: String, chat: Chat, shown: List<String>, fresh: Boolean): Sealed {
        val k = kept
        val device = k?.device
        if (phase != Phase.Ready || device == null) throw ApiException(0, "Unlock encrypted messages first.")
        fun allowed(m: Members) = if (chat.kind == "group") m.people.filter { it.self || shown.any { s -> s.equals(it.id, true) } } else if (fits(m, chat)) m.people else null
        var all = members(channel, fresh)
        var to = allowed(all)
        if (to == null && !fresh) { all = members(channel, true); to = allowed(all) }
        if (to == null) throw ApiException(0, "This conversation’s members don’t match its encryption keys.")
        if (to.any { it.changed }) throw ApiException(0, "Someone’s security code changed. Review it before sending.")
        if (to.any { !it.self } && to.none { !it.self && it.to.isNotEmpty() }) throw ApiException(0, "Nobody here can receive encrypted messages yet.")
        val primary = to.flatMap { it.to }
        val envelope = withContext(Dispatchers.Default) { Seal.seal(text, channel, k.user, device, primary + to.flatMap { it.notify }.take((Seal.MAX_RECIPIENTS - primary.size).coerceAtLeast(0))) }
        if (sent.size > 200) sent.remove(sent.keys.first())
        sent[(envelope["sig"] as JsonPrimitive).content] = text
        saw(chat)
        return Sealed(envelope, all.version)
    }

    /* ------------------------------------------- not falling back silently */

    enum class Mode { Plain, Encrypt, Refuse }

    private suspend fun saw(chat: Chat) {
        val k = kept ?: return
        val s = k.chats[chat.key] ?: Seen()
        val now = System.currentTimeMillis()
        if (s.at != null && now - s.at < 60_000 && s.offAt == null) return
        save(k.copy(chats = k.chats + (chat.key to Seen(now, null, s.offAt ?: s.consumed))))
    }

    @Serializable private data class StateRecord(val record: JsonElement? = null)

    /** A chat that was encrypted here only stops being so when one of its people signed for that. */
    suspend fun mode(chat: Chat, channel: String?, serverSays: Boolean): Mode {
        starting?.join()
        if (serverSays) { if (phase == Phase.Ready) saw(chat); return Mode.Encrypt }
        val k = kept
        val s = k?.chats?.get(chat.key)
        if (s?.at == null || channel == null || s.offAt != null) return Mode.Plain
        if (phase != Phase.Ready) return Mode.Refuse
        return quiet {
            val off = Seal.off(store.api.get<StateRecord>("/api/e2ee/channels/${enc(channel)}/state").record) ?: return@quiet Mode.Refuse
            fun signer(m: Members) = m.people.find { it.id == off.user }?.signers?.get(off.device)
            var all = members(channel)
            if (signer(all) == null) all = members(channel, true)
            val by = signer(all)
            val pair = if (chat.kind == "dm") { if (!fits(all, chat)) return@quiet Mode.Refuse; listOf(k.user, chat.id) } else null
            val ok = by != null && by.trusted && off.signedBy(by.pub) && off.fits(channel, pair, all.people.map { it.id }, by.revokedAt, System.currentTimeMillis(), s.at, s.consumed)
            if (!ok) return@quiet Mode.Refuse
            kept?.let { save(it.copy(chats = it.chats + (chat.key to s.copy(offAt = off.ts)))) }
            Mode.Plain
        } ?: Mode.Refuse
    }

    private companion object { const val FRESH = 60_000L }
}

/** One small file, sealed with a key that Android keeps and never gives out. */
private class Vault(context: Context) {
    private val file = File(context.noBackupFilesDir, "e2ee")

    private fun key(make: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(NAME, null) as? SecretKey)?.let { return it }
        if (!make) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }

    @Synchronized
    fun read(): String? = runCatching {
        val b = file.readBytes()
        Cipher.getInstance(AES).run { init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, b, 0, 12)); doFinal(b, 12, b.size - 12) }.decodeToString()
    }.getOrNull()

    @Synchronized
    fun write(what: () -> String?) {
        val text = what() ?: return
        val c = Cipher.getInstance(AES).apply { init(Cipher.ENCRYPT_MODE, key(true)) }
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(c.iv + c.doFinal(text.encodeToByteArray()))
        tmp.renameTo(file)
    }

    @Synchronized
    fun clear() {
        file.delete()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(NAME) }
    }

    private companion object {
        const val NAME = "toka-e2ee"
        const val AES = "AES/GCM/NoPadding"
    }
}
