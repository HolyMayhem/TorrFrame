package tv.torrframe.features.player

import tv.torrframe.core.models.LibraryItem
import tv.torrframe.core.models.TorrentFile

fun preferredVideo(item: LibraryItem?, files: List<TorrentFile>): TorrentFile? =
    (if (item?.inProgress == true) files.firstOrNull { it.id == item.lastFileId && (it.hash.isBlank() || it.hash == item.lastFileHash) } else null)
        ?: files.singleOrNull()

// LibVLC may emit EOF on a truncated stream. Only a position near the real end qualifies.
internal fun completedEpisode(position: Long, duration: Long): Boolean =
    duration > 0 && position >= duration - minOf(5_000L, duration / 20)
