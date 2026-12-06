package app.hapi.companion.feature.preview

import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.hapi.companion.R
import app.hapi.companion.feature.chat.LocalChatMedia
import app.hapi.companion.feature.chat.blocks.GeneratedAudioPlayer
import app.hapi.companion.feature.chat.blocks.GeneratedFileActions
import app.hapi.companion.feature.chat.blocks.GeneratedMediaKind
import app.hapi.companion.feature.chat.blocks.generatedMediaKind
import app.hapi.companion.ui.markdown.CodeBlock
import app.hapi.companion.ui.markdown.Markdown
import app.hapi.protocol.chat.GeneratedImageBlock
import coil.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.hapi.companion.feature.chat.blocks.DownloadProgress
import app.hapi.companion.feature.chat.blocks.DownloadProgressPanel
import coil.imageLoader
import androidx.core.net.toUri

/** Text previews read at most this much of a file. */
private const val TEXT_PREVIEW_LIMIT_BYTES = 512 * 1024

/**
 * The preview pane: the third column beside the chat on wide windows, a
 * full-screen overlay on narrow ones. System Back closes it first.
 * [sessionFile] hosts the Files viewer (it brings its own top bar) for
 * workspace files; everything else gets a title bar with a close button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreviewPane(
    target: PreviewTarget,
    onClose: () -> Unit,
    sessionFile: @Composable (PreviewTarget.SessionFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)
    if (target is PreviewTarget.SessionFile) {
        Box(modifier.fillMaxSize()) { sessionFile(target) }
        return
    }
    val title = when (target) {
        is PreviewTarget.Generated -> target.block.fileName
        is PreviewTarget.Image -> target.title
        is PreviewTarget.SessionFile -> target.path
    }
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.preview_close))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (target) {
                is PreviewTarget.Generated -> GeneratedPreview(target.block)
                is PreviewTarget.Image -> ZoomableBox {
                    AsyncImage(
                        model = target.model,
                        imageLoader = target.loader,
                        contentDescription = target.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                is PreviewTarget.SessionFile -> Unit
            }
        }
    }
}

private sealed interface Fetch {
    data object Loading : Fetch
    class Ready(val file: File) : Fetch
    class Failed(val message: String?) : Fetch
}

@Composable
private fun GeneratedPreview(block: GeneratedImageBlock) {
    val media = LocalChatMedia.current
    val gateway = block.gateway
    val url = remember(block.imageId) { media.generatedImageUrl(block.imageId) }
    val plainLoader = LocalContext.current.imageLoader
    val kind = remember(block.mimeType, block.fileName) {
        previewKind(block.mimeType, block.fileName) { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
    }

    // Images stream through Coil: the gateway URL on the plain loader, or the
    // authed, disk-cached hub endpoint.
    if (generatedMediaKind(block.mimeType) == GeneratedMediaKind.IMAGE) {
        val model = gateway?.url ?: url
        val loader = if (gateway != null) plainLoader else media.imageLoader
        if (model != null && loader != null) {
            ZoomableBox {
                AsyncImage(
                    model = model,
                    imageLoader = loader,
                    contentDescription = block.fileName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            return
        }
    }
    // Gateway video/audio play straight from the Range-capable URL.
    if (gateway != null && kind == PreviewKind.VIDEO) {
        VideoPreview(gateway.url.toUri())
        return
    }
    if (gateway != null && kind == PreviewKind.AUDIO) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
            GeneratedAudioPlayer(gateway.url, block.fileName)
        }
        return
    }

    var progress by remember(block.imageId) { mutableStateOf<DownloadProgress?>(null) }
    val startedAt = remember(block.imageId) { SystemClock.elapsedRealtime() }
    val fetch by produceState<Fetch>(Fetch.Loading, block.imageId) {
        val gatewayFetcher = media.fetchGatewayMedia
        val fetcher = media.fetchGeneratedMedia
        value = try {
            when {
                gateway != null && gatewayFetcher != null ->
                    Fetch.Ready(gatewayFetcher(gateway, block.imageId, block.fileName) { progress = it })
                fetcher != null && url != null -> Fetch.Ready(fetcher(url, block.imageId, block.fileName))
                else -> Fetch.Failed(null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Fetch.Failed(t.message)
        }
    }
    when (val state = fetch) {
        Fetch.Loading -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            DownloadProgressPanel(progress = progress, startedAtMillis = startedAt, onCancel = null)
        }
        is Fetch.Failed -> PreviewMessage(state.message ?: stringResource(R.string.preview_failed))
        is Fetch.Ready -> FilePreview(state.file, block, kind)
    }
}

/** Routes a downloaded file to its renderer. */
@Composable
private fun FilePreview(file: File, block: GeneratedImageBlock, kind: PreviewKind) {
    when (kind) {
        PreviewKind.PDF -> PdfViewer(file)
        PreviewKind.IMAGE -> ZoomableBox {
            AsyncImage(
                model = file,
                contentDescription = block.fileName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        PreviewKind.TEXT -> TextFilePreview(file, block.fileName)
        PreviewKind.VIDEO -> VideoPreview(Uri.fromFile(file))
        PreviewKind.AUDIO -> Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
            GeneratedAudioPlayer(file.absolutePath, block.fileName)
        }
        PreviewKind.UNSUPPORTED -> UnsupportedPreview(file, block)
    }
}

private class TextPreview(val text: String, val truncated: Boolean)

@Composable
private fun TextFilePreview(file: File, fileName: String) {
    val preview by produceState<TextPreview?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                file.inputStream().use { input ->
                    val bytes = readUpTo(input, TEXT_PREVIEW_LIMIT_BYTES + 1)
                    val truncated = bytes.size > TEXT_PREVIEW_LIMIT_BYTES
                    TextPreview(
                        String(bytes, 0, minOf(bytes.size, TEXT_PREVIEW_LIMIT_BYTES), Charsets.UTF_8),
                        truncated,
                    )
                }
            }.getOrElse { TextPreview("", truncated = false) }
        }
    }
    val content = preview ?: return PreviewLoading()
    val ext = fileExtension(fileName)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (content.truncated) {
            Text(
                stringResource(R.string.preview_text_truncated, TEXT_PREVIEW_LIMIT_BYTES / 1024),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (ext == "md" || ext == "mdx" || ext == "markdown") {
            Markdown(text = content.text, modifier = Modifier.fillMaxWidth())
        } else {
            CodeBlock(code = content.text, language = ext.ifEmpty { null }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** `InputStream.readNBytes` is API 33+; minSdk is 26. */
private fun readUpTo(input: java.io.InputStream, limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (out.size() < limit) {
        val read = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

@Composable
private fun VideoPreview(uri: Uri) {
    val view = remember(uri) { arrayOfNulls<VideoView>(1) }
    DisposableEffect(uri) { onDispose { view[0]?.stopPlayback() } }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context ->
                VideoView(context).apply {
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    setVideoURI(uri)
                    setMediaController(MediaController(context).also { it.setMediaPlayer(this) })
                    setOnPreparedListener { start() }
                    view[0] = this
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun UnsupportedPreview(file: File, block: GeneratedImageBlock) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(R.drawable.ic_file),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            stringResource(R.string.preview_unsupported),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        GeneratedFileActions(file, block, allowPreview = false)
    }
}
