package io.github.eagle10021.stickerlauncher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle

/** Debug builds only: publishes a silent media session so that music features can be checked. */
class DemoPlayerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = session ?: MediaSession(applicationContext, "demo").also { session = it }
        val art = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        Canvas(art).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 256f, 256f, 0xfff48fb1.toInt(), 0xff7e57c2.toInt(), Shader.TileMode.CLAMP) })
        fun publish(playing: Boolean) {
            session.setPlaybackState(PlaybackState.Builder().setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 42_000, if (playing) 1f else 0f)
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO).build())
        }
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = publish(true)
            override fun onPause() = publish(false)
            override fun onSeekTo(pos: Long) {
                android.util.Log.i("CapsuleDemo", "seek $pos")
                session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, pos, 1f)
                    .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SEEK_TO).build())
            }
        })
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Test Song")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Demo Player").putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art).putLong(MediaMetadata.METADATA_KEY_DURATION, 205_000).build())
        publish(intent.getBooleanExtra("playing", true))
        session.isActive = true
        finish()
    }

    private companion object { var session: MediaSession? = null }
}
