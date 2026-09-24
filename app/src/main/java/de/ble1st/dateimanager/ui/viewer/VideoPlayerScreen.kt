package de.ble1st.dateimanager.ui.viewer

import androidx.compose.ui.res.stringResource
import de.ble1st.dateimanager.R
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/** Eigene Wiedergabe über die Bordmittel [VideoView]/[MediaController] statt einer zusätzlichen
 * Player-Bibliothek (z. B. Media3/ExoPlayer) – für lokale Dateien reicht das für Play/Pause/Suchen
 * völlig aus, und der volle Dateizugriff erlaubt direktes Abspielen über eine file://-URI. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoPlayerScreen(path: String, title: String, onBack: () -> Unit) {
    val videoViewHolder = remember { arrayOfNulls<VideoView>(1) }
    DisposableEffect(path) {
        onDispose { videoViewHolder[0]?.stopPlayback() }
    }

    Scaffold(
        topBar = {
            LargeTopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    VideoView(context).apply {
                        videoViewHolder[0] = this
                        val controller = MediaController(context)
                        controller.setAnchorView(this)
                        setMediaController(controller)
                        setVideoURI(Uri.fromFile(File(path)))
                        setOnPreparedListener { player -> player.isLooping = false; start() }
                    }
                },
            )
        }
    }
}
