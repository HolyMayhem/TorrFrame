package tv.torrframe.features.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import tv.torrframe.core.models.LibraryItem
import tv.torrserve.torrentsearch.model.ReleaseMetadata
import tv.torrserve.torrentsearch.model.ReleaseMetadataParser

/** Playback observations belong to one file. Promote them only for known single-video torrents. */
internal class ObservedReleaseMetadata {
    private val files = LinkedHashMap<String, ReleaseMetadata>()

    @Synchronized fun singleVideoTorrents(items: List<LibraryItem>): Map<String, ReleaseMetadata> {
        if (files.isEmpty()) return emptyMap()
        return items.mapNotNull { item ->
            val file = item.files.filter { it.isVideo }.singleOrNull() ?: return@mapNotNull null
            files["${item.hash}:${file.id}"]?.let { item.hash to it }
        }.toMap()
    }

    @Synchronized fun isEmpty() = files.isEmpty()

    @androidx.annotation.OptIn(UnstableApi::class)
    fun observe(player: Player) {
        val id = player.currentMediaItem?.mediaId?.takeIf { identity.matches(it) } ?: return
        val formats = player.currentTracks.groups.map { group ->
            group.type to (0 until group.length).map(group::getTrackFormat)
        }
        val video = formats.filter { it.first == C.TRACK_TYPE_VIDEO }.flatMap { it.second }.maxByOrNull { it.width.toLong() * it.height }
        val audio = formats.filter { it.first == C.TRACK_TYPE_AUDIO }.flatMap { it.second }
        val subtitles = formats.filter { it.first == C.TRACK_TYPE_TEXT }.flatMap { it.second }
        if (video == null && audio.isEmpty() && subtitles.isEmpty()) return
        val value = ReleaseMetadata(
            resolution = video?.let(::resolution),
            videoCodecs = listOfNotNull(video?.sampleMimeType?.let(videoCodecs::get)).toSet(),
            color = listOfNotNull(video?.colorInfo?.colorTransfer?.let(transfers::get)).toSet(),
            audioLanguages = audio.flatMap { language(it.language) }.toSet(),
            audioCodecs = audio.mapNotNull { audioCodecs[it.sampleMimeType] }.toSet(),
            subtitleLanguages = subtitles.flatMap { language(it.language) }.toSet(),
            hasSubtitles = true.takeIf { subtitles.isNotEmpty() },
        )
        if (value == ReleaseMetadata()) return
        synchronized(this) {
            files[id] = value.merge(files.remove(id) ?: ReleaseMetadata())
            while (files.size > 64) files.remove(files.keys.first())
        }
    }

    private fun language(value: String?) = ReleaseMetadataParser.reportedLanguages(value.orEmpty().substringBefore('-'))

    private fun resolution(format: Format) = when {
        format.height >= 2000 || format.width >= 3600 -> "2160p"
        format.height >= 1340 || format.width >= 2400 -> "1440p"
        format.height >= 1000 || format.width >= 1800 -> "1080p"
        format.height >= 680 || format.width >= 1180 -> "720p"
        format.height >= 400 && format.width > 0 -> "480p"
        else -> null
    }

    private companion object {
        val identity = Regex("(?:[a-f0-9]{40}|[a-f0-9]{64}):[0-9]+")
        val videoCodecs = mapOf("video/avc" to "H.264", "video/hevc" to "H.265", "video/av01" to "AV1",
            "video/x-vnd.on2.vp9" to "VP9", "video/dolby-vision" to "Dolby Vision")
        val audioCodecs = mapOf("audio/ac3" to "AC3", "audio/eac3" to "E-AC3", "audio/mp4a-latm" to "AAC",
            "audio/vnd.dts" to "DTS", "audio/vnd.dts.hd" to "DTS-HD MA", "audio/true-hd" to "TrueHD",
            "audio/eac3-joc" to "Dolby Atmos")
        val transfers = mapOf(C.COLOR_TRANSFER_HLG to "HLG", C.COLOR_TRANSFER_ST2084 to "HDR", C.COLOR_TRANSFER_SDR to "SDR")
    }
}
