package de.ble1st.dateimanager.ui.browser

import android.content.res.Resources
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.video.VideoFrameDecoder
import coil3.video.videoFrameMillis
import de.ble1st.dateimanager.data.FileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun FileThumbnail(entry: FileEntry, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    if (entry.isDirectory) {
        Box(
            modifier = modifier
                .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    val lowerName = entry.name.lowercase()
    val isImage = lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") || lowerName.endsWith(".png") || lowerName.endsWith(".gif") || lowerName.endsWith(".webp")
    val isVideo = lowerName.endsWith(".mp4") || lowerName.endsWith(".mkv") || lowerName.endsWith(".webm") || lowerName.endsWith(".avi")

    if (isImage) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(entry.file)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
    } else if (isVideo) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(entry.file)
                .videoFrameMillis(1000)
                .decoderFactory(VideoFrameDecoder.Factory())
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
    } else if (lowerName.endsWith(".apk")) {
        // Als Bitmap statt Drawable: spart die (abgekündigte) Accompanist-DrawablePainter-Brücke,
        // und das APK-Parsen läuft nicht mehr auf dem Main-Thread.
        var icon by remember(entry.file.absolutePath) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(entry.file.absolutePath) {
            icon = withContext(Dispatchers.IO) {
                try {
                    val pm = context.packageManager
                    val info = pm.getPackageArchiveInfo(entry.file.absolutePath, 0) ?: return@withContext null
                    info.applicationInfo?.sourceDir = entry.file.absolutePath
                    info.applicationInfo?.publicSourceDir = entry.file.absolutePath
                    info.applicationInfo?.loadIcon(pm)?.toBitmap(width = 96, height = 96)?.asImageBitmap()
                } catch (e: IllegalArgumentException) {
                    // Beschädigtes oder unlesbares APK – dann eben das Standard-Symbol.
                    null
                } catch (e: Resources.NotFoundException) {
                    // APK ohne auflösbares Icon – Standard-Symbol bleibt.
                    null
                }
            }
        }
        val currentIcon = icon
        if (currentIcon != null) {
            Image(
                bitmap = currentIcon,
                contentDescription = null,
                modifier = modifier
            )
        } else {
            DefaultIcon(modifier)
        }
    } else {
        DefaultIcon(modifier)
    }
}

@Composable
private fun DefaultIcon(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Filled.Description, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
