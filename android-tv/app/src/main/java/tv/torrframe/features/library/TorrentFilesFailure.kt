package tv.torrframe.features.library

import java.io.IOException
import tv.torrframe.R
import tv.torrframe.core.models.TorrentFile

enum class TorrentFilesIssue { Missing, Unavailable, Unsupported }

class TorrentFilesFailure internal constructor(
    val issue: TorrentFilesIssue,
    val extensions: List<String> = emptyList(),
    val hasFilesWithoutExtension: Boolean = false,
) : IOException() {
    val resource: Int get() = when (issue) {
        TorrentFilesIssue.Missing -> R.string.library_torrent_missing
        TorrentFilesIssue.Unavailable -> R.string.library_files_unavailable
        TorrentFilesIssue.Unsupported -> when {
            extensions.isEmpty() -> R.string.library_files_extensionless
            hasFilesWithoutExtension -> R.string.library_files_mixed_extensions
            else -> R.string.library_files_unsupported_extensions
        }
    }

    fun formatArgs(): Array<Any> {
        if (extensions.isEmpty()) return emptyArray()
        val suffixes = extensions.take(8).joinToString(", ") { ".$it" }
        return arrayOf(if (extensions.size > 8) "$suffixes, …" else suffixes)
    }
}

internal fun noVideoFiles(files: List<TorrentFile>): TorrentFilesFailure {
    if (files.isEmpty()) return TorrentFilesFailure(TorrentFilesIssue.Unavailable)
    val extensions = files.map { it.extension }
    return TorrentFilesFailure(TorrentFilesIssue.Unsupported,
        extensions.filterNotNull().distinct().sorted(), extensions.any { it == null })
}
