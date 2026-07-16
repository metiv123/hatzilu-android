package com.matzuka.app.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.CountDownTimer
import android.service.voice.VoiceInteractionSession
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.matzuka.app.alert.AlertActionReceiver
import com.matzuka.app.app.SosApplication
import kotlinx.coroutines.launch

/** A dependency-light emergency surface isolated from the Compose UI process. */
class SosVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {
    private var incidentId = ""
    private var deadlineAt = 0L
    private var dismissReceiverRegistered = false
    private var timer: CountDownTimer? = null
    private var remainingView: TextView? = null
    private val diagnostics get() = (context.applicationContext as SosApplication).diagnostics
    private val scope get() = (context.applicationContext as SosApplication).applicationScope

    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val dismissedId = intent?.getStringExtra(ARG_INCIDENT_ID).orEmpty()
            if (dismissedId.isBlank() || dismissedId == incidentId) finish()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(ACTION_DISMISS_SESSION)
        ContextCompat.registerReceiver(context, dismissReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        dismissReceiverRegistered = true
    }

    override fun onDestroy() {
        timer?.cancel()
        timer = null
        if (dismissReceiverRegistered) runCatching { context.unregisterReceiver(dismissReceiver) }
        dismissReceiverRegistered = false
        scope.launch { diagnostics.event("session", "destroyed", "incident=$incidentId") }
        super.onDestroy()
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        incidentId = args?.getString(ARG_INCIDENT_ID).orEmpty()
        if (incidentId.isBlank()) {
            scope.launch { diagnostics.event("session", "blank_session_ignored", "flags=$showFlags") }
            finish()
            return
        }
        deadlineAt = System.currentTimeMillis() + COUNTDOWN_MS
        startCountdown()
        context.sendBroadcast(
            Intent(context, AlertActionReceiver::class.java)
                .setAction(AlertActionReceiver.ACTION_SESSION_SHOWN)
                .putExtra(AlertActionReceiver.EXTRA_INCIDENT_ID, incidentId)
                .putExtra(AlertActionReceiver.EXTRA_SESSION_DEADLINE, deadlineAt),
        )
        scope.launch {
            diagnostics.event(
                "session",
                "shown_confirmed",
                "incident=$incidentId flags=$showFlags deadline=$deadlineAt",
            )
        }
    }

    override fun onCreateContentView(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28))
            setBackgroundColor(Color.WHITE)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(textView("שמעתי שקראת לעזרה", 32f, true))
        remainingView = textView("הסלמה אוטומטית בעוד 30 שניות", 23f, false).also {
            root.addView(it, marginTop = dp(22))
        }
        root.addView(actionButton("אני בסדר") {
            send(AlertActionReceiver.ACTION_CANCEL)
            finish()
        }, marginTop = dp(30))
        root.addView(actionButton("הזעק עזרה עכשיו") {
            send(AlertActionReceiver.ACTION_ESCALATE)
            finish()
        }, marginTop = dp(18))
        scope.launch { diagnostics.event("session", "content_created_native") }
        return root
    }

    private fun startCountdown() {
        timer?.cancel()
        val duration = (deadlineAt - System.currentTimeMillis()).coerceAtLeast(1_000L)
        timer = object : CountDownTimer(duration, 250L) {
            override fun onTick(millisUntilFinished: Long) {
                val seconds = ((millisUntilFinished + 999L) / 1_000L).coerceAtLeast(0L)
                remainingView?.text = "אם לא תתקבל תגובה, תישלח הודעה ותתחיל שיחה בעוד $seconds שניות"
            }

            override fun onFinish() {
                remainingView?.text = "מזעיק עזרה עכשיו"
                send(AlertActionReceiver.ACTION_ESCALATE)
                finish()
            }
        }.start()
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(context).apply {
        text = label
        textSize = 25f
        isAllCaps = false
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(76))
    }

    private fun textView(value: String, size: Float, bold: Boolean) = TextView(context).apply {
        text = value
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(Color.BLACK)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun LinearLayout.addView(view: View, marginTop: Int) {
        val params = (view.layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.topMargin = marginTop
        view.layoutParams = params
        addView(view)
    }

    private fun send(action: String) {
        if (incidentId.isBlank()) return
        context.sendBroadcast(
            Intent(context, AlertActionReceiver::class.java)
                .setAction(action)
                .putExtra(AlertActionReceiver.EXTRA_INCIDENT_ID, incidentId),
        )
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    companion object {
        const val ARG_INCIDENT_ID = "incident_id"
        const val ARG_DEADLINE_AT = "deadline_at"
        const val ACTION_DISMISS_SESSION = "com.matzuka.app.DISMISS_EMERGENCY_SESSION"
        private const val COUNTDOWN_MS = 30_000L
    }
}
