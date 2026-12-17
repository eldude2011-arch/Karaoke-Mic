package ro.karaoke.mic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Ține microfonul pornit și cu ecranul stins sau când pui muzică din altă aplicație.
 * Notificarea are butoane (mut, înregistrare, oprire). Opțional anunță „se redă”,
 * ca mașina / boxa să treacă pe sursa Bluetooth.
 */
class MicService : Service() {

    private var engine: MicEngine? = null
    private var session: MediaSession? = null
    private val main = Handler(Looper.getMainLooper())
    private val controls: () -> Unit = { main.post { updateNotification() } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_MUTE -> { Karaoke.muted = !Karaoke.muted; Karaoke.controlsChanged(); return START_NOT_STICKY }
            ACTION_RECORD -> {
                if (Karaoke.running) { Karaoke.recordWanted = !Karaoke.recordWanted; Karaoke.controlsChanged() }
                return START_NOT_STICKY
            }
            ACTION_SESSION -> { applySession(); updateNotification(); return START_NOT_STICKY }
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Microfon pornit", NotificationManager.IMPORTANCE_LOW)
        )
        applySession()
        startForeground(1, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        Karaoke.controlListeners.add(controls)
        if (engine == null) engine = MicEngine(this).also { it.start() }
        return START_NOT_STICKY
    }

    /** Pornește / oprește anunțul „se redă muzică” după setare. */
    private fun applySession() {
        if (Karaoke.mediaSession && session == null) {
            session = MediaSession(this, "KaraokeMic").apply {
                setCallback(object : MediaSession.Callback() {
                    // butonul play/pauză de pe volan sau de pe boxă = mut / activ
                    override fun onPause() { Karaoke.muted = true; Karaoke.controlsChanged() }
                    override fun onPlay() { Karaoke.muted = false; Karaoke.controlsChanged() }
                    override fun onStop() { stopSelf() }
                })
                setMetadata(
                    MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, "Microfon karaoke")
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, "Karaoke Mic")
                        .build()
                )
                isActive = true
            }
            updateSessionState()
        } else if (!Karaoke.mediaSession && session != null) {
            session?.release()
            session = null
        }
    }

    private fun updateSessionState() {
        session?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
                .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build()
        )
    }

    @Suppress("DEPRECATION")
    private fun action(icon: Int, title: String, act: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(
            this, code, Intent(this, MicService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Action.Builder(icon, title, pi).build()
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val text = buildString {
            append(if (Karaoke.muted) "Microfonul e pe MUT" else "Microfonul e pornit")
            if (Karaoke.recordWanted) append(" · ● înregistrez")
        }
        val b = Notification.Builder(this, CHANNEL)
            .setContentTitle("Karaoke Mic")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(action(android.R.drawable.ic_lock_silent_mode,
                if (Karaoke.muted) "Activează" else "Mut", ACTION_MUTE, 2))
            .addAction(action(android.R.drawable.ic_menu_save,
                if (Karaoke.recordWanted) "Oprește înregistrarea" else "Înregistrează", ACTION_RECORD, 3))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Oprește", ACTION_STOP, 1))
        session?.let {
            b.setStyle(Notification.MediaStyle().setMediaSession(it.sessionToken).setShowActionsInCompactView(0, 1, 2))
        }
        return b.build()
    }

    private fun updateNotification() {
        if (engine == null) return
        updateSessionState()
        getSystemService(NotificationManager::class.java).notify(1, buildNotification())
    }

    override fun onDestroy() {
        Karaoke.controlListeners.remove(controls)
        engine?.stop()
        engine = null
        session?.release()
        session = null
        Karaoke.muted = false
        Karaoke.controlsChanged()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "mic"
        const val ACTION_STOP = "ro.karaoke.mic.STOP"
        const val ACTION_MUTE = "ro.karaoke.mic.MUTE"
        const val ACTION_RECORD = "ro.karaoke.mic.RECORD"
        const val ACTION_SESSION = "ro.karaoke.mic.SESSION"
    }
}
