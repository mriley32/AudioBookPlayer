package com.audiobook.player

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.OpenableColumns
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.audiobook.player.service.AudioPlaybackService
import com.audiobook.player.ui.screens.PlayerScreen
import com.audiobook.player.ui.theme.AudiobookPlayerTheme

class MainActivity : ComponentActivity() {
    
    private var playbackService: AudioPlaybackService? = null
    private var serviceBound by mutableStateOf(false)
    
    // Playback state
    private var isPlaying by mutableStateOf(false)
    private var currentPosition by mutableLongStateOf(0L)
    private var duration by mutableLongStateOf(0L)
    private var currentTitle by mutableStateOf("No file selected")
    private var albumArt by mutableStateOf<Bitmap?>(null)
    private var hasMedia by mutableStateOf(false)
    
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            // Service is bound via getInstance() pattern
            playbackService = AudioPlaybackService.getInstance()
            serviceBound = true
            
            playbackService?.addPlaybackListener(playbackListener)
            
            // Update initial state
            playbackService?.let { service ->
                isPlaying = service.isPlaying()
                currentPosition = service.getCurrentPosition()
                duration = service.getDuration()
                currentTitle = service.getCurrentTitle()
                albumArt = service.getCurrentAlbumArt()
                hasMedia = service.hasMedia()
            }
        }
        
        override fun onServiceDisconnected(name: ComponentName?) {
            playbackService?.removePlaybackListener(playbackListener)
            playbackService = null
            serviceBound = false
        }
    }
    
    private val playbackListener = object : AudioPlaybackService.PlaybackListener {
        override fun onPlaybackStateChanged(isPlaying: Boolean, position: Long, duration: Long) {
            this@MainActivity.isPlaying = isPlaying
            currentPosition = position
            this@MainActivity.duration = duration
        }
        
        override fun onTrackChanged(title: String, uri: Uri?, albumArt: Bitmap?) {
            currentTitle = title
            this@MainActivity.albumArt = albumArt
            hasMedia = uri != null
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Start and bind to service
        val serviceIntent = Intent(this, AudioPlaybackService::class.java)
        startService(serviceIntent)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        
        setContent {
            AudiobookPlayerTheme {
                val fileLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    android.util.Log.d("AudiobookPlayer", "File picker returned uri: $uri")
                    
                    if (uri == null) {
                        android.util.Log.d("AudiobookPlayer", "User cancelled file selection")
                        return@rememberLauncherForActivityResult
                    }
                    
                    // Try to get persistent permission (may fail for some URIs)
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (e: SecurityException) {
                        android.util.Log.w("AudiobookPlayer", "Could not get persistable permission: ${e.message}")
                        // Continue anyway - we still have temporary access
                    }
                    
                    // Get filename
                    val fileName = getFileName(uri)
                    android.util.Log.d("AudiobookPlayer", "File name: $fileName")
                    
                    // Get service - use playbackService if bound, otherwise try getInstance()
                    val service = playbackService ?: AudioPlaybackService.getInstance()
                    
                    if (service != null) {
                        android.util.Log.d("AudiobookPlayer", "Loading file via service")
                        
                        // Make sure we have the listener attached
                        if (playbackService == null) {
                            playbackService = service
                            service.addPlaybackListener(playbackListener)
                        }
                        
                        // Load and play
                        service.loadAndPlay(uri, fileName)
                        
                        // Update UI state immediately 
                        currentTitle = fileName
                        albumArt = service.getCurrentAlbumArt()
                        hasMedia = true
                    } else {
                        android.util.Log.e("AudiobookPlayer", "Service is NULL! Cannot load file.")
                    }
                }
                
                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { permissions ->
                    val allGranted = permissions.values.all { it }
                    if (allGranted) {
                        fileLauncher.launch(arrayOf("audio/*"))
                    }
                }
                
                PlayerScreen(
                    currentTitle = currentTitle,
                    isPlaying = isPlaying,
                    currentPosition = currentPosition,
                    duration = duration,
                    albumArt = albumArt,
                    hasMedia = hasMedia,
                    onSelectFile = {
                        if (checkPermissions()) {
                            fileLauncher.launch(arrayOf("audio/*"))
                        } else {
                            requestPermissions(permissionLauncher)
                        }
                    },
                    onPlayPause = {
                        playbackService?.togglePlayPause()
                    },
                    onSkipBackward = {
                        playbackService?.skipBackward()
                    },
                    onSkipForward = {
                        playbackService?.skipForward()
                    },
                    onSeekTo = { position ->
                        playbackService?.seekTo(position.toInt())
                    }
                )
            }
        }
    }
    
    private fun getFileName(uri: Uri): String {
        var name = "Unknown"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIndex >= 0) {
                name = cursor.getString(nameIndex)
            }
        }
        return name
    }
    
    private fun checkPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
    
    private fun requestPermissions(
        launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>
    ) {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        launcher.launch(permissions)
    }
    
    override fun onStart() {
        super.onStart()
        // Reconnect to service if needed
        if (!serviceBound) {
            val serviceIntent = Intent(this, AudioPlaybackService::class.java)
            bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        } else {
            // Refresh state from service
            playbackService?.let { service ->
                isPlaying = service.isPlaying()
                currentPosition = service.getCurrentPosition()
                duration = service.getDuration()
                currentTitle = service.getCurrentTitle()
                albumArt = service.getCurrentAlbumArt()
                hasMedia = service.hasMedia()
            }
        }
    }
    
    override fun onDestroy() {
        super.onDestroy()
        playbackService?.removePlaybackListener(playbackListener)
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
    }
}
