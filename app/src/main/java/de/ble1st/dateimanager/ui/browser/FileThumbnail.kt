package de.ble1st.dateimanager.ui.browser

import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import de.ble1st.dateimanager.data.FileEntry
import java.io.File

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
                .decoderFactory { result, options, _ -> VideoFrameDecoder(result.source, options) }
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
    } else if (lowerName.endsWith(".apk")) {
        var icon by remember { mutableStateOf<Drawable?>(null) }
        LaunchedEffect(entry.file.absolutePath) {
            try {
                val pm = context.packageManager
                val info = pm.getPackageArchiveInfo(entry.file.absolutePath, 0)
                if (info != null) {
                    info.applicationInfo?.sourceDir = entry.file.absolutePath
                    info.applicationInfo?.publicSourceDir = entry.file.absolutePath
                    icon = info.applicationInfo?.loadIcon(pm)
                }
            } catch (e: Exception) {
                // ignore
            }
        }
        if (icon != null) {
            Image(
                painter = rememberDrawablePainter(icon),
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
