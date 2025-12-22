package com.audiobook.player.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.MediaBrowserServiceCompat
import androidx.media.session.MediaButtonReceiver
import com.audiobook.player.MainActivity
import com.audiobook.player.R

class AudioPlaybackService : MediaBrowserServiceCompat() {

    companion object {
        const val CHANNEL_ID = "audiobook_playback_channel"
        const val NOTIFICATION_ID = 1
        const val ACTION_SKIP_BACKWARD = "com.audiobook.player.SKIP_BACKWARD"
        const val ACTION_SKIP_FORWARD = "com.audiobook.player.SKIP_FORWARD"
        const val SKIP_TIME_MS = 10000L // 10 seconds
        
        private var instance: AudioPlaybackService? = null
        
        fun getInstance(): AudioPlaybackService? = instance
    }

    private var mediaPlayer: MediaPlayer? = null
    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var audioManager: AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    
    private var currentUri: Uri? = null
    private var currentTitle: String = "Unknown"
    private var currentAlbumArt: android.graphics.Bitmap? = null
    
    private val handler = Handler(Looper.getMainLooper())
    private var progressUpdateRunnable: Runnable? = null
    
    // Listeners for UI updates
    private val playbackListeners = mutableListOf<PlaybackListener>()
    
    interface PlaybackListener {
        fun onPlaybackStateChanged(isPlaying: Boolean, position: Long, duration: Long)
        fun onTrackChanged(title: String, uri: Uri?, albumArt: android.graphics.Bitmap?)
    }
    
    fun addPlaybackListener(listener: PlaybackListener) {
        playbackListeners.add(listener)
    }
    
    fun removePlaybackListener(listener: PlaybackListener) {
        playbackListeners.remove(listener)
    }
    
    private fun notifyPlaybackStateChanged() {
        val isPlaying = mediaPlayer?.isPlaying ?: false
        val position = mediaPlayer?.currentPosition?.toLong() ?: 0L
        val duration = mediaPlayer?.duration?.toLong() ?: 0L
        playbackListeners.forEach { it.onPlaybackStateChanged(isPlaying, position, duration) }
    }
    
    private fun notifyTrackChanged() {
        playbackListeners.forEach { it.onTrackChanged(currentTitle, currentUri, currentAlbumArt) }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pause()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createNotificationChannel()
        initializeMediaSession()
        
        // Register noisy receiver (headphones unplugged)
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        ContextCompat.registerReceiver(
            this,
            noisyReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        
        setupAudioFocus()
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        android.util.Log.d("AudiobookPlayer", "Audio focus changed: $focusChange")
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                mediaPlayer?.setVolume(1.0f, 1.0f)
                // If we were ducked or temporarily paused, we might want to resume here
                // but for now let's just restore volume
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                mediaPlayer?.setVolume(0.3f, 0.3f)
            }
        }
    }

    private fun setupAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
        }
    }

    private fun requestAudioFocus(): Boolean {
        if (hasAudioFocus) return true

        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.requestAudioFocus(it) } ?: AudioManager.AUDIOFOCUS_REQUEST_FAILED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }

        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        android.util.Log.d("AudiobookPlayer", "Audio focus request result: $result (GRANTED=${AudioManager.AUDIOFOCUS_REQUEST_GRANTED})")
        return hasAudioFocus
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }

    private fun initializeMediaSession() {
        mediaSession = MediaSessionCompat(this, "AudiobookPlayer").apply {
            setCallback(mediaSessionCallback)
            
            // Set initial playback state
            setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(getAvailableActions())
                    .setState(PlaybackStateCompat.STATE_STOPPED, 0, 1f)
                    .build()
            )
            
            isActive = true
        }
        
        sessionToken = mediaSession.sessionToken
    }

    private fun getAvailableActions(): Long {
        return PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_PLAY_PAUSE or
                PlaybackStateCompat.ACTION_STOP or
                PlaybackStateCompat.ACTION_SEEK_TO or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_REWIND or
                PlaybackStateCompat.ACTION_FAST_FORWARD
    }

    private val mediaSessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlay() {
            play()
        }

        override fun onPause() {
            pause()
        }

        override fun onStop() {
            stop()
        }

        override fun onSeekTo(pos: Long) {
            seekTo(pos.toInt())
        }

        override fun onSkipToNext() {
            skipForward()
        }

        override fun onSkipToPrevious() {
            skipBackward()
        }

        override fun onRewind() {
            skipBackward()
        }

        override fun onFastForward() {
            skipForward()
        }
        
        override fun onPlayFromUri(uri: Uri?, extras: Bundle?) {
            uri?.let { loadAndPlay(it, extras?.getString("title") ?: "Unknown") }
        }
        
        override fun onCustomAction(action: String?, extras: Bundle?) {
            when (action) {
                ACTION_SKIP_BACKWARD -> skipBackward()
                ACTION_SKIP_FORWARD -> skipForward()
            }
        }
    }

    fun loadAndPlay(uri: Uri, title: String) {
        currentUri = uri
        currentTitle = title
        currentAlbumArt = extractAlbumArt(uri)
        
        mediaPlayer?.release()
        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            
            setDataSource(this@AudioPlaybackService, uri)
            prepareAsync()
            
            setOnPreparedListener {
                updateMetadata()
                notifyTrackChanged()
                play()
            }
            
            setOnCompletionListener {
                android.util.Log.d("AudiobookPlayer", "Playback completed")
                // Reset to beginning so play() will work again
                it.seekTo(0)
                updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                stopProgressUpdates()
                updateNotification()
                notifyPlaybackStateChanged()
            }
            
            setOnErrorListener { _, _, _ ->
                updatePlaybackState(PlaybackStateCompat.STATE_ERROR)
                true
            }
        }
    }

    fun play() {
        android.util.Log.d("AudiobookPlayer", "play() called, mediaPlayer=$mediaPlayer")
        
        if (!requestAudioFocus()) {
            android.util.Log.w("AudiobookPlayer", "Could not gain audio focus")
        }
        
        mediaPlayer?.let { player ->
            android.util.Log.d("AudiobookPlayer", "Starting/Resuming playback")
            player.start()
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
            startForeground(NOTIFICATION_ID, buildNotification())
            startProgressUpdates()
            notifyPlaybackStateChanged()
        } ?: run {
            android.util.Log.e("AudiobookPlayer", "Cannot play - mediaPlayer is null!")
        }
    }

    fun pause() {
        mediaPlayer?.let { player ->
            player.pause()
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
            updateNotification()
            stopProgressUpdates()
            notifyPlaybackStateChanged()
        }
    }

    fun stop() {
        mediaPlayer?.let { player ->
            player.stop()
            player.release()
        }
        mediaPlayer = null
        
        updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        stopProgressUpdates()
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifyPlaybackStateChanged()
    }

    fun skipForward() {
        mediaPlayer?.let { player ->
            val currentPos = player.currentPosition
            val duration = player.duration
            
            // Limit skip to avoid seeking past the end (which triggers onCompletion)
            // Leave at least 1 second at the end
            val newPosition = (currentPos + SKIP_TIME_MS).toInt()
                .coerceAtMost(duration - 1000)
            
            if (newPosition > currentPos) {
                android.util.Log.d("AudiobookPlayer", "Skipping forward from $currentPos to $newPosition (duration: $duration)")
                player.seekTo(newPosition)
                updatePlaybackState(
                    if (player.isPlaying) PlaybackStateCompat.STATE_PLAYING 
                    else PlaybackStateCompat.STATE_PAUSED
                )
                notifyPlaybackStateChanged()
            } else {
                android.util.Log.d("AudiobookPlayer", "Already near end, skip forward ignored")
            }
        }
    }

    fun skipBackward() {
        mediaPlayer?.let { player ->
            val newPosition = (player.currentPosition - SKIP_TIME_MS).toInt()
                .coerceAtLeast(0)
            player.seekTo(newPosition)
            updatePlaybackState(
                if (player.isPlaying) PlaybackStateCompat.STATE_PLAYING 
                else PlaybackStateCompat.STATE_PAUSED
            )
            notifyPlaybackStateChanged()
        }
    }

    fun seekTo(position: Int) {
        mediaPlayer?.let { player ->
            player.seekTo(position)
            updatePlaybackState(
                if (player.isPlaying) PlaybackStateCompat.STATE_PLAYING 
                else PlaybackStateCompat.STATE_PAUSED
            )
            notifyPlaybackStateChanged()
        }
    }
    
    fun togglePlayPause() {
        mediaPlayer?.let { player ->
            if (player.isPlaying) pause() else play()
        }
    }
    
    fun isPlaying(): Boolean = mediaPlayer?.isPlaying ?: false
    
    fun getCurrentPosition(): Long = mediaPlayer?.currentPosition?.toLong() ?: 0L
    
    fun getDuration(): Long = mediaPlayer?.duration?.toLong() ?: 0L
    
    fun getCurrentTitle(): String = currentTitle
    
    fun getCurrentAlbumArt(): android.graphics.Bitmap? = currentAlbumArt
    
    fun hasMedia(): Boolean = mediaPlayer != null

    private fun extractAlbumArt(uri: Uri): android.graphics.Bitmap? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            val art = retriever.embeddedPicture
            if (art != null) {
                return BitmapFactory.decodeByteArray(art, 0, art.size)
            }
        } catch (e: Exception) {
            android.util.Log.e("AudiobookPlayer", "Error extracting album art: ${e.message}")
        } finally {
            retriever.release()
        }
        return null
    }

    private fun updateMetadata() {
        val metadataBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, currentTitle)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, mediaPlayer?.duration?.toLong() ?: 0L)
        
        currentAlbumArt?.let {
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, it)
        }
        
        mediaSession.setMetadata(metadataBuilder.build())
    }

    private fun updatePlaybackState(state: Int) {
        val position = mediaPlayer?.currentPosition?.toLong() ?: 0L
        
        val stateBuilder = PlaybackStateCompat.Builder()
            .setActions(getAvailableActions())
            .setState(state, position, 1f)
            
            // Add custom actions for 10-second skip
            .addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    ACTION_SKIP_BACKWARD,
                    "Rewind 10s",
                    R.drawable.ic_replay_10
                ).build()
            )
            .addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    ACTION_SKIP_FORWARD,
                    "Forward 10s",
                    R.drawable.ic_forward_10
                ).build()
            )
        
        mediaSession.setPlaybackState(stateBuilder.build())
    }

    private fun startProgressUpdates() {
        progressUpdateRunnable = object : Runnable {
            override fun run() {
                notifyPlaybackStateChanged()
                handler.postDelayed(this, 1000)
            }
        }
        handler.post(progressUpdateRunnable!!)
    }

    private fun stopProgressUpdates() {
        progressUpdateRunnable?.let { handler.removeCallbacks(it) }
        progressUpdateRunnable = null
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val isPlaying = mediaPlayer?.isPlaying ?: false

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(currentTitle)
            .setContentText(if (isPlaying) "Playing" else "Paused")
            .setSmallIcon(R.drawable.ic_headphones)
            .setLargeIcon(currentAlbumArt ?: BitmapFactory.decodeResource(resources, R.drawable.ic_headphones))
            .setContentIntent(contentIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .addAction(
                R.drawable.ic_replay_10,
                "Rewind 10s",
                MediaButtonReceiver.buildMediaButtonPendingIntent(
                    this,
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                )
            )
            .addAction(
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                if (isPlaying) "Pause" else "Play",
                MediaButtonReceiver.buildMediaButtonPendingIntent(
                    this,
                    PlaybackStateCompat.ACTION_PLAY_PAUSE
                )
            )
            .addAction(
                R.drawable.ic_forward_10,
                "Forward 10s",
                MediaButtonReceiver.buildMediaButtonPendingIntent(
                    this,
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                )
            )
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun updateNotification() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        return BrowserRoot("root", null)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        result.sendResult(mutableListOf())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MediaButtonReceiver.handleIntent(mediaSession, intent)
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        
        stopProgressUpdates()
        mediaPlayer?.release()
        mediaPlayer = null
        
        mediaSession.release()
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusChangeListener)
        }
        
        try {
            unregisterReceiver(noisyReceiver)
        } catch (_: Exception) {}
    }
}
