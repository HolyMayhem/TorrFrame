package tv.torrframe.phoneRemote.api

internal data class RemoteSearchRange(val start: Int, val end: Int)

internal fun remoteSearchRange(total: Int, offset: Int, expectedVersion: Int, currentVersion: Int): RemoteSearchRange {
    require(offset >= 0)
    val start = if (expectedVersion == currentVersion) offset.coerceAtMost(total) else 0
    return RemoteSearchRange(start, start + minOf(total - start, 60))
}
