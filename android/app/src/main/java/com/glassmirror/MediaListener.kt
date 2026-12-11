package com.glassmirror

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService

/** Needs "Notification access". Reads the active media session (Spotify, YouTube Music, ...). */
class MediaListener : NotificationListenerService() {
    private val handler = Handler(Looper.getMainLooper())
    private var msm: MediaSessionManager? = null
    private val callbacks = LinkedHashMap<MediaController, MediaController.Callback>()
    private var lastKey = ""

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        rebuild(list)
    }

    override fun onListenerConnected() {
        Hub.notifAccess.value = true
        val m = getSystemService(MediaSessionManager::class.java)
        msm = m
        val me = ComponentName(this, MediaListener::class.java)
        try {
            m.addOnActiveSessionsChangedListener(sessionsListener, me, handler)
            rebuild(m.getActiveSessions(me))
        } catch (_: SecurityException) {
            Hub.notifAccess.value = false
        }
    }

    override fun onListenerDisconnected() {
        Hub.notifAccess.value = false
        clearCallbacks()
        msm?.removeOnActiveSessionsChangedListener(sessionsListener)
    }

    private fun clearCallbacks() {
        callbacks.forEach { (c, cb) -> c.unregisterCallback(cb) }
        callbacks.clear()
    }

    private fun rebuild(list: List<MediaController>?) {
        clearCallbacks()
        list?.forEach { c ->
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
                override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
                override fun onSessionDestroyed() = refresh()
            }
            c.registerCallback(cb, handler)
            callbacks[c] = cb
        }
        refresh()
    }

    private fun refresh() {
        val best = callbacks.keys.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: callbacks.keys.firstOrNull()
        if (best == null) {
            lastKey = ""
            Hub.media.value = MediaInfo()
            Hub.rawArt.value = null
            return
        }
        val md = best.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val bmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        val appName = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(best.packageName, 0)).toString()
        } catch (_: Exception) {
            best.packageName
        }
        val playing = best.playbackState?.state == PlaybackState.STATE_PLAYING
        Hub.media.value = MediaInfo(title, artist, appName, playing)

        // only swap artwork when the track changes or art arrives late
        val key = "$title|$artist"
        if (bmp != null || key != lastKey) Hub.rawArt.value = bmp
        lastKey = key
    }
}
