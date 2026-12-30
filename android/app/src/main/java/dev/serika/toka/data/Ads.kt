package dev.serika.toka.data

import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val ADS = "https://cdn.serika.dev"

/** A Serika Ads native ad, as in src/lib/ads.ts on the website. */
@Serializable
data class Ad(
    val id: Int = 0,
    val title: String = "",
    val description: String? = null,
    val imageUrl: String? = null,
    val clickUrl: String = "",
    val impressionPixel: String = "",
    val uiConfig: JsonObject? = null,
) {
    val host get() = clickUrl.toHttpUrlOrNull()?.queryParameter("redirect")?.toHttpUrlOrNull()?.host?.removePrefix("www.").orEmpty()
    val cta get() = (uiConfig?.get("buttonText") as? JsonPrimitive)?.contentOrNull?.take(30)?.ifBlank { null } ?: "Learn more"

    /** Clicks and views are only ever reported to Serika Ads itself. */
    val valid get() = id > 0 && title.isNotBlank() && clickUrl.startsWith("$ADS/") && impressionPixel.startsWith("$ADS/")
}

/** After the 4th post, then every 12th, like the website. */
fun isAdPosition(index: Int) = index >= 3 && (index - 3) % 12 == 0

/** Ads by slot for as long as the app runs, so scrolling back shows (and counts) the same one. */
class Ads(private val store: Store) {
    private val slots = HashMap<String, Ad?>()
    private val seen = HashSet<String>()

    /** Serika+ members never load an ad; nor does anyone signed in until we know whether they are one. */
    val placement: Int? get() = store.config.adPlacementId.takeIf { if (store.signedIn) store.me?.isPremium == false else true }

    suspend fun load(slot: String): Ad? {
        val id = placement ?: return null
        if (slot in slots) return slots[slot]
        val ad = runCatching { store.api.get<Ad>("$ADS/api/embed?placementId=$id&type=native&format=json") }.getOrNull()?.takeIf { it.valid }
        slots[slot] = ad
        return ad
    }

    /** Counted once per slot, after a second on screen. */
    fun viewed(slot: String, ad: Ad) {
        if (seen.add(slot)) store.scope.launch { runCatching { store.api.call("GET", ad.impressionPixel, null) } }
    }
}

