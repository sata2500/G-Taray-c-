package com.gtarayici.browser.bridge

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Aracın sorusu; yanıt bildirimden ya da köprü sayfasından verilir. */
data class BridgeQuestion(val id: Int, val text: String, val options: List<String>)

/**
 * Aracın size bildirdikleri ve sorduğu sorular. Yazı araçtan geldiği için bildirimin başlığı her zaman köprüyü söyler;
 * araç başka bir uygulamanın bildirimini taklit edemez.
 */
class BridgeMessages(private val context: Context) {
    private val _question = MutableStateFlow<BridgeQuestion?>(null)
    val question: StateFlow<BridgeQuestion?> = _question.asStateFlow()

    private var last = 0
    private var onAnswer: ((String?) -> Unit)? = null

    fun notify(text: String): Boolean = show(ID_NOTE, builder(R.string.bridge_note_title, text).build())

    /** Yeni soru öncekinin yerine geçer; önceki yanıtsız kapanır. Bildirim gösterilemese de soru köprü sayfasında durur. */
    @Synchronized
    fun ask(text: String, options: List<String>, onAnswer: (String?) -> Unit): Int {
        this.onAnswer?.invoke(null)
        val question = BridgeQuestion(++last, text, options)
        this.onAnswer = onAnswer
        _question.value = question
        val builder = builder(R.string.bridge_question_title, text)
        options.forEachIndexed { i, option -> builder.addAction(action(option, choose(question.id, i, option))) }
        // Android bildirimde en çok üç düğme gösterir; üç seçenek varken yazılı yanıt köprü sayfasındadır.
        if (options.size < 3) {
            val input = RemoteInput.Builder(KEY_ANSWER).setLabel(context.getString(R.string.bridge_question_hint)).build()
            // Yanıtın eklenebilmesi için değiştirilebilir olmalı; hedefi açıkça bu uygulamanın alıcısıdır.
            val reply = PendingIntent.getBroadcast(context, REQUEST + 9, intent(question.id), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(action(context.getString(R.string.bridge_question_reply), reply, input))
        }
        show(ID_QUESTION, builder.setAutoCancel(false).build())
        return question.id
    }

    /** [id] sorusu hâlâ açıksa yanıtlar. */
    @Synchronized
    fun answer(id: Int, text: String) {
        if (_question.value?.id != id || text.isBlank()) return
        val callback = onAnswer
        close()
        callback?.invoke(text.trim().take(MAX_ANSWER))
    }

    /** Araç beklemekten vazgeçti. */
    @Synchronized
    fun cancel(id: Int) {
        if (_question.value?.id == id) close()
    }

    /** Oturum bitti: yanıtlanamayacak soru ekranda kalmasın. Bildirilen haber kalır. */
    @Synchronized
    fun end() = close()

    private fun close() {
        onAnswer = null
        _question.value = null
        manager()?.cancel(ID_QUESTION)
    }

    private fun builder(title: Int, text: String) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_bridge)
        .setContentTitle(context.getString(title))
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setAutoCancel(true)
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, BrowserActivity::class.java).setAction(BrowserActivity.ACTION_OPEN_BRIDGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )

    // Yanıt, telefonda iş yapan aracı yönlendirir: kilitli ekranda önce kilit açılmalı.
    private fun action(title: String, intent: PendingIntent, input: RemoteInput? = null) =
        NotificationCompat.Action.Builder(0, title, intent).setAuthenticationRequired(true).apply { input?.let(::addRemoteInput) }.build()

    private fun intent(id: Int) = Intent(context, BridgeActionReceiver::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_ID, id)

    private fun choose(id: Int, index: Int, option: String) =
        PendingIntent.getBroadcast(context, REQUEST + index, intent(id).putExtra(KEY_ANSWER, option), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun manager() = context.getSystemService(NotificationManager::class.java)

    private fun show(id: Int, notification: android.app.Notification): Boolean {
        val manager = manager() ?: return false
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.bridge_channel_messages), NotificationManager.IMPORTANCE_HIGH))
        if (!manager.areNotificationsEnabled()) return false
        return runCatching { manager.notify(id, notification) }
            .onFailure { Diagnostics.log("ileti gösterilemedi: ${it.javaClass.simpleName}", "köprü") }
            .isSuccess
    }

    companion object {
        const val ACTION_ANSWER = "com.gtarayici.browser.bridge.ANSWER"
        const val EXTRA_ID = "soru"
        const val KEY_ANSWER = "yanit"
        const val MAX_ANSWER = 2_000
        private const val CHANNEL = "kopru_ileti"
        private const val ID_NOTE = 4240
        private const val ID_QUESTION = 4241
        private const val REQUEST = 20
    }
}
