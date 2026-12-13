package tv.torrframe.core.telemetry

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.torrframe.BuildConfig
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

internal data class TelemetryTime(val wall: Long, val elapsed: Long) {
    val day: LocalDate get() = Instant.ofEpochMilli(wall).atOffset(ZoneOffset.UTC).toLocalDate()
}

internal fun TelemetryState.mayAttempt(time: TelemetryTime): Boolean {
    if (successDay == time.day || successDeviceDay == time.day || attemptDay == time.day && attemptCount >= 3) return false
    if (attemptWall == 0L) return true
    val interval = if (time.elapsed >= attemptElapsed) time.elapsed - attemptElapsed
        else if (time.wall >= attemptWall) time.wall - attemptWall else time.elapsed
    val delay = when {
        successDeviceDay == attemptDay -> 60 * 60_000L
        attemptCount >= 3 -> 4 * 60 * 60_000L
        attemptCount == 2 -> 60 * 60_000L
        else -> 15 * 60_000L
    }
    return interval >= maxOf(delay, retryAfter)
}

/** Uses the host's main scope for lifecycle, and one serialized private store for disk state. */
class TelemetryController internal constructor(
    private val scope: CoroutineScope, private val preferences: TelemetryPersistence,
    private val transport: TelemetryTransport?, private val snapshot: () -> DeviceSnapshot,
    private val appearance: () -> TelemetryAppearance,
    private val clock: () -> TelemetryTime = { TelemetryTime(System.currentTimeMillis(), SystemClock.elapsedRealtime()) },
    private val delayMillis: Long = 12_000,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {
    private val mutex = Mutex()
    private var state = TelemetryState(consent = TelemetryConsent.Loading)
    private var visible = false
    private var schedule: Job? = null
    @Volatile private var generation = 0L
    private val mutable = MutableStateFlow(TelemetryConsent.Loading)
    val consent = mutable.asStateFlow()

    constructor(context: Context, scope: CoroutineScope, appearance: () -> TelemetryAppearance) : this(
        scope, TelemetryPreferences(context, BuildConfig.DEBUG),
        telemetryEndpoint(BuildConfig.TELEMETRY_ENDPOINT, BuildConfig.DEBUG)?.let(::HttpTelemetryTransport),
        { DeviceSnapshot.read(context) }, appearance)

    suspend fun initialize() {
        mutex.withLock {
            if (state.consent != TelemetryConsent.Loading) return
            val stored = withContext(io) { preferences.read() }
            state = stored.fromStoredChoice()
            if (state != stored) save(state)
            mutable.value = state.consent
        }
        scheduleForeground()
    }

    fun foreground(value: Boolean) {
        visible = value
        if (!value) { schedule?.cancel(); schedule = null }
        else scheduleForeground()
    }

    suspend fun choose(enabled: Boolean): Boolean {
        if (mutable.value == TelemetryConsent.Loading) return false
        if (!enabled) mutable.value = TelemetryConsent.Disabled
        val revision = ++generation
        schedule?.cancel(); schedule = null
        val saved = mutex.withLock {
            if (revision != generation) return@withLock false
            val next = if (enabled) {
                if (state.consent == TelemetryConsent.Enabled) state
                else TelemetryState(TelemetryConsent.Enabled, true, UUID.randomUUID().toString(),
                    explicitlyEnabled = true, extended = true)
            } else TelemetryState(TelemetryConsent.Disabled, true)
            val stored = save(next)
            if (!enabled || stored) {
                state = next
                if (revision == generation) mutable.value = next.consent
            }
            stored
        }
        if (revision == generation) scheduleForeground()
        return saved
    }

    internal fun changeInAppScope(operation: suspend () -> Boolean, result: (Boolean) -> Unit) {
        scope.launch { result(operation()) }
    }

    suspend fun reset(): Boolean {
        if (mutable.value != TelemetryConsent.Enabled) return false
        val revision = ++generation
        schedule?.cancel(); schedule = null
        val saved = mutex.withLock {
            if (revision != generation || mutable.value != TelemetryConsent.Enabled) return@withLock false
            val next = TelemetryState(TelemetryConsent.Enabled, true, UUID.randomUUID().toString(),
                attemptWall = state.attemptWall, attemptElapsed = state.attemptElapsed,
                attemptCount = state.attemptCount, attemptDay = state.attemptDay,
                retryAfter = state.retryAfter, explicitlyEnabled = true, extended = state.extended)
            save(next).also { if (it) state = next }
        }
        if (revision == generation) scheduleForeground()
        return saved
    }

    fun record(feature: TelemetryFeature) = record(setOf(feature), emptySet())

    internal fun record(features: Set<TelemetryFeature>, counts: Set<TelemetryCounter>) {
        if (mutable.value != TelemetryConsent.Enabled || !visible) return
        val revision = generation
        scope.launch {
            mutex.withLock {
                if (revision != generation || mutable.value != TelemetryConsent.Enabled) return@withLock
                noteDay(clock().day, features.fold(0) { mask, feature -> mask or feature.bit }, counts)
            }
        }
    }

    internal fun searchCompleted(source: String, snapshot: tv.torrserve.torrentsearch.model.SearchSnapshot) {
        val answered = snapshot.sources.filter { it.answered }.map { it.id }.toSet()
        val byProvider = mapOf("jackett" to TelemetryFeature.Jackett, "prowlarr" to TelemetryFeature.Prowlarr,
            "jacred" to TelemetryFeature.JacRed, "torrserver" to TelemetryFeature.TorrServerSearch, "torznab" to TelemetryFeature.Torznab)
        val features = answered.mapNotNull(byProvider::get).toMutableSet()
        if (source == "all") features += TelemetryFeature.UnifiedSearch
        if (answered.any { it !in byProvider }) features += TelemetryFeature.TorrentSearch
        record(features, if (snapshot.results.isEmpty()) setOf(TelemetryCounter.Searches)
            else setOf(TelemetryCounter.Searches, TelemetryCounter.SearchResults))
    }

    private suspend fun payload(id: String?, usage: UsageReport?, extended: Boolean): TelemetryPayload {
        val device = withContext(io) { snapshot() }
        val preferences = appearance()
        return TelemetryPayload(id, device, preferences.language, preferences.theme, usage,
            preferences.dimensions(device).takeIf { extended })
    }

    private suspend fun previewState() = mutex.withLock {
        if (mutable.value == TelemetryConsent.Enabled) state else TelemetryState()
    }

    suspend fun preview(): String {
        val current = previewState()
        // The technical preview always redacts the local identifier.
        return payload(null, current.pending(clock().day), current.extended).json().toString(2)
    }

    internal suspend fun privacy(context: Context, language: String): List<PrivacySection> {
        val current = previewState()
        val day = clock().day
        val usage = current.days[day]?.let { UsageReport(day, it, current.counts[day].orEmpty()) }
        return privacySections(context, language, payload(null, usage, current.extended), current.consent)
    }

    private fun scheduleForeground() {
        if (!visible || mutable.value != TelemetryConsent.Enabled || schedule?.isActive == true) return
        schedule = scope.launch {
            mutex.withLock {
                if (mutable.value == TelemetryConsent.Enabled) {
                    val time = clock()
                    val gap = time.wall - state.lastForeground
                    val session = if (state.lastForeground == 0L || gap >= 30 * 60_000L)
                        setOf(TelemetryCounter.Sessions) else emptySet()
                    noteDay(time.day, 0, session, time.wall)
                }
            }
            delay(delayMillis)
            while (isActive && visible && mutable.value == TelemetryConsent.Enabled) {
                heartbeat()
                delay(5 * 60_000L)
            }
        }
    }

    private suspend fun heartbeat() {
        val activeTransport = transport
        val revision = generation
        val time = clock()
        val ticket = mutex.withLock {
            if (!visible || mutable.value != TelemetryConsent.Enabled || state.id == null) return
            noteDay(time.day, 0, foregroundTime = time.wall)
            if (activeTransport == null || !state.mayAttempt(time)) return
            val next = state.copy(attemptDay = time.day, attemptElapsed = time.elapsed, attemptWall = time.wall,
                attemptCount = if (state.attemptDay == time.day) state.attemptCount + 1 else 1, retryAfter = 0)
            if (!save(next)) return
            state = next
            Triple(requireNotNull(next.id), next.pending(time.day), next.extended)
        }
        val result = try {
            checkNotNull(activeTransport).send(payload(ticket.first, ticket.second, ticket.third))
        } catch (_: IOException) { TelemetryReceipt(null) }
        mutex.withLock {
            if (revision != generation || mutable.value != TelemetryConsent.Enabled || !visible) return
            val acknowledged = result.usage?.takeIf { it == ticket.second?.date }
            val next = if (result.day != null) state.copy(successDay = result.day, successDeviceDay = time.day, successWall = clock().wall,
                days = acknowledged?.let { state.days - it } ?: state.days,
                counts = acknowledged?.let { state.counts - it } ?: state.counts, extended = result.extended)
            else state.copy(retryAfter = result.retryMillis)
            if (save(next)) state = next
        }
    }

    private suspend fun noteDay(today: LocalDate, mask: Int, events: Set<TelemetryCounter> = emptySet(),
        foregroundTime: Long = state.lastForeground) {
        val days = state.days.filterKeys { it >= today.minusDays(7) && it <= today }.toMutableMap()
        days[today] = (days[today] ?: 0) or mask
        val counts = state.counts.filterKeys { it in days }.toMutableMap()
        if (events.isNotEmpty()) counts[today] = counts[today].orEmpty().toMutableMap().apply {
            for (event in events) this[event] = ((this[event] ?: 0) + 1).coerceAtMost(DAILY_COUNTER_LIMIT)
        }
        val next = state.copy(days = days, counts = counts, lastForeground = foregroundTime)
        if (next != state && save(next)) state = next
    }

    private suspend fun save(next: TelemetryState) = withContext(io) {
        try { preferences.write(next); true } catch (_: IOException) { false }
    }
}
