package dev.serika.toka.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dev.serika.toka.BuildConfig
import dev.serika.toka.MainActivity
import dev.serika.toka.R
import dev.serika.toka.TokaApp
import dev.serika.toka.data.Store
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

object Push {
    fun init(context: Context) {
        if (FirebaseApp.getApps(context).isNotEmpty()) return
        FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder().setApplicationId(BuildConfig.FIREBASE_APP_ID).setProjectId(BuildConfig.FIREBASE_PROJECT)
                .setGcmSenderId(BuildConfig.FIREBASE_SENDER).setApiKey(BuildConfig.FIREBASE_API_KEY).build(),
        )
    }

    private suspend fun token(): String? = withTimeoutOrNull(20_000) {
        suspendCancellableCoroutine { cont -> FirebaseMessaging.getInstance().token.addOnCompleteListener { cont.resume(if (it.isSuccessful) it.result else null) } }
    }

    /** Tell Toka this phone wants the signed-in person's notifications. Safe to repeat. */
    fun register(store: Store) {
        if (!store.signedIn) return
        store.scope.launch { runCatching { token()?.let { store.api.post("/api/push/devices", "token" to it, "platform" to "android") } } }
    }

    suspend fun forget(store: Store) {
        val token = withTimeoutOrNull(3_000) { token() } ?: return
        store.api.call("DELETE", "/api/push/devices", store.api.jsonBody("token" to token))
    }
}

/** Draws what a push says. */
object Notifier {
    private const val GROUP = "toka"

    /** The chat on screen, as a route: its messages are being read already. */
    @Volatile var reading: String? = null

    /** A chat was opened: what's in the shade about it has been seen. */
    fun seen(context: Context, channelId: String) = NotificationManagerCompat.from(context).run { cancel("message:$channelId", 1); cancel("request:$channelId", 1) }

    private fun channel(type: String) = when (type) {
        "like", "retweet" -> "activity"
        "follow", "follow_request", "follow_accept" -> "follows"
        "message", "message_request" -> "messages"
        else -> "replies"
    }

    fun channels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannelGroup(NotificationChannelGroup(GROUP, "Toka"))
        manager.createNotificationChannels(
            listOf(
                NotificationChannel("messages", "Messages and requests", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel("replies", "Replies, mentions and quotes", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel("follows", "New followers and requests", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel("activity", "Likes and reposts", NotificationManager.IMPORTANCE_LOW),
            ).onEach { it.group = GROUP },
        )
    }

    private fun round(source: Bitmap): Bitmap {
        val out = createBitmap(192, 192)
        val side = minOf(source.width, source.height)
        val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side).scale(192, 192)
        Canvas(out).drawCircle(96f, 96f, 96f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) })
        return out
    }

    suspend fun show(context: Context, data: Map<String, String>) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val title = data["title"]?.takeIf { it.isNotBlank() } ?: return
        val body = data["body"].orEmpty()
        val route = data["route"]?.takeIf { it.startsWith("/") } ?: "/notifications"
        val tag = data["tag"] ?: route
        val chat = data["type"].orEmpty().startsWith("message")
        if (chat && route == reading) return
        val avatar = data["avatar"]?.let { url ->
            withTimeoutOrNull(4_000) {
                val result = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).size(192).allowHardware(false).build())
                (result as? SuccessResult)?.image?.toBitmap()?.let(::round)
            }
        }
        val open = PendingIntent.getActivity(
            context, tag.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.ROUTE, route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val channel = channel(data["type"].orEmpty())
        val manager = NotificationManagerCompat.from(context)
        fun base() = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_notification).setColor(0xFF8B5CF6.toInt()).setGroup(GROUP).setAutoCancel(true)
        manager.notify(
            tag, 1,
            base().setContentTitle(title).setContentText(body.ifEmpty { null }).setStyle(if (body.isEmpty()) null else NotificationCompat.BigTextStyle().bigText(body))
                .setLargeIcon(avatar).setContentIntent(open).setCategory(if (chat) NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_SOCIAL).setOnlyAlertOnce(channel == "activity").build(),
        )
        manager.notify(GROUP, 0, base().setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).setStyle(NotificationCompat.InboxStyle()).build())
    }

    /** The notifications page is open: what's in the shade has been seen. */
    fun clear(store: Store) = NotificationManagerCompat.from(store.context).cancelAll()
}

class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = Push.register((application as TokaApp).store)

    // Already on a background thread, and the process may end when this returns.
    override fun onMessageReceived(message: RemoteMessage) {
        val store = (application as TokaApp).store
        if (!store.signedIn) return
        runBlocking { Notifier.show(this@PushService, message.data) }
        store.scope.launch { if (message.data["type"].orEmpty().startsWith("message")) store.loadUnread() else store.unreadNotifications++ }
    }
}
