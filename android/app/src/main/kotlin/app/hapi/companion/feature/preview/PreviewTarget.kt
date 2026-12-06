package app.hapi.companion.feature.preview

import androidx.compose.runtime.staticCompositionLocalOf
import app.hapi.companion.feature.chat.blocks.resolveFileMimeType
import app.hapi.protocol.chat.GeneratedImageBlock
import coil.ImageLoader
import java.util.Locale

/**
 * Something the chat asked to preview beside the transcript (the third pane
 * on wide windows, a full-screen overlay on narrow ones).
 */
sealed interface PreviewTarget {
    /** Stable identity: reopening the same thing must not reset the pane. */
    val key: String

    /** A workspace file (chat file citations / links) — the Files viewer, embedded. */
    data class SessionFile(val path: String, val line: Int?) : PreviewTarget {
        override val key: String get() = "file:$path"
    }

    /** A hub-generated media block (image, PDF, text, video, audio, other). */
    class Generated(val block: GeneratedImageBlock) : PreviewTarget {
        override val key: String get() = "generated:${block.imageId}"
    }

    /** An already-resolvable image (markdown `![](…)`): Coil model + the loader that can fetch it. */
    class Image(val model: Any, val loader: ImageLoader, val title: String) : PreviewTarget {
        override val key: String get() = "image:$model"
    }
}

/** Chat surfaces call this instead of their own dialog / external intent when present. */
fun interface PreviewOpener {
    fun open(target: PreviewTarget)
}

/** Null outside a chat that hosts a preview pane: callers keep their legacy behaviour. */
val LocalPreviewOpener = staticCompositionLocalOf<PreviewOpener?> { null }

/** How the preview pane renders a downloaded file. */
enum class PreviewKind { IMAGE, PDF, TEXT, VIDEO, AUDIO, UNSUPPORTED }

private val TEXT_EXTENSIONS = setOf(
    "txt", "md", "mdx", "markdown", "log", "csv", "tsv", "json", "jsonl", "yaml", "yml", "toml", "ini",
    "xml", "html", "htm", "css", "scss", "js", "mjs", "cjs", "ts", "tsx", "jsx", "kt", "kts", "java",
    "py", "rb", "go", "rs", "c", "h", "cc", "cpp", "hpp", "cs", "swift", "m", "sh", "bash", "zsh",
    "sql", "gradle", "properties", "env", "diff", "patch", "vue", "svelte", "lua", "dart", "php", "r",
)

private val TEXT_MIME_TYPES = setOf(
    "application/json", "application/xml", "application/javascript", "application/x-yaml",
    "application/yaml", "application/toml", "application/x-sh", "application/sql",
)

fun fileExtension(fileName: String): String =
    fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)

/**
 * Picks the renderer from the wire mime type, falling back to the file
 * extension when the hub only says `application/octet-stream`.
 */
fun previewKind(
    wireMimeType: String?,
    fileName: String,
    resolveExtension: (String) -> String? = { null },
): PreviewKind {
    val mime = resolveFileMimeType(wireMimeType, fileName, resolveExtension).lowercase(Locale.ROOT)
    val ext = fileExtension(fileName)
    return when {
        mime == "application/pdf" || ext == "pdf" -> PreviewKind.PDF
        mime.startsWith("image/") && ext != "svg" && mime != "image/svg+xml" -> PreviewKind.IMAGE
        mime.startsWith("video/") -> PreviewKind.VIDEO
        mime.startsWith("audio/") -> PreviewKind.AUDIO
        mime.startsWith("text/") || mime in TEXT_MIME_TYPES || ext in TEXT_EXTENSIONS || ext == "svg" -> PreviewKind.TEXT
        else -> PreviewKind.UNSUPPORTED
    }
}
