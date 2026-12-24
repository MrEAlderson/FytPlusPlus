package de.marcely.fytplusplus.privacy.gnss

import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * Downloads broadcast ephemerides (RINEX navigation files) and keeps the latest few on disk, so
 * they survive a restart of the app and outlast a drive without mobile data.
 *
 * Files are named after their source and hour, e.g. `WTZR00DEU_2026355_03.rnx.gz`.
 */
class EphemerisStore(private val dir: File, private val http: Http = Http.DEFAULT) {

    /** Fetches a URL; separated so tests can run without a network. */
    fun interface Http {
        /** The body, null on 404 (not published yet / station off). Throws IOException otherwise. */
        @Throws(IOException::class)
        fun get(url: String): ByteArray?

        companion object {
            val DEFAULT = Http { url ->
                val connection = URL(url).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 20_000
                    connection.instanceFollowRedirects = true
                    connection.setRequestProperty("User-Agent", "FYT++")
                    when (val code = connection.responseCode) {
                        HttpURLConnection.HTTP_OK -> connection.inputStream.use { readLimited(it, MAX_DOWNLOAD_BYTES) }
                        HttpURLConnection.HTTP_NOT_FOUND, 403, 410 -> null
                        else -> throw IOException("HTTP $code")
                    }
                } catch (_: FileNotFoundException) {
                    null
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    sealed interface Result {
        /** A file for the newest available hour is already here. */
        data class UpToDate(val source: String) : Result
        data class Downloaded(val source: String, val bytes: Int) : Result
        data class Failed(val reason: String) : Result
        /** [clear] was called during the download, so what came was thrown away. */
        data object Outdated : Result
    }

    /** Held for a whole [refresh], downloads included. Never wait for it anywhere else. */
    private val refreshLock = Any()

    // The files and these are guarded by the store itself, which is only ever held for a moment: the GPS
    // daemon waits just 100 ms for an answer.
    private var cachedKey: String? = null
    private var cachedRecords: List<NavRecord> = emptyList()
    /** Counts the calls of [clear]. */
    private var generation = 0

    /**
     * Makes sure the newest hourly file of [countryIso3]'s stations (or of the worldwide file for
     * [StationCatalog.WORLDWIDE]) is here. Blocking: call off the main thread.
     */
    fun refresh(countryIso3: String, nowMillis: Long): Result = synchronized(refreshLock) {
        val generation = synchronized(this) {
            dir.mkdirs()
            prune(nowMillis)
            this.generation
        }
        if (countryIso3 == StationCatalog.WORLDWIDE) return refreshWorldwide(nowMillis, generation)

        val stations = StationCatalog.stationsFor(countryIso3)
        if (stations.isEmpty()) return refreshWorldwide(nowMillis, generation)
        val currentHour = Math.floorDiv(nowMillis, HOUR_MS)
        var attempts = 0
        // An hour's file appears some minutes after the hour ends: try the last one, then the one before.
        for (hoursBack in 1..2) {
            val hour = currentHour - hoursBack
            stations.firstOrNull { cacheFile(name(it), hour).exists() }?.let { return Result.UpToDate(name(it)) }
            for (station in stations) {
                if (attempts >= MAX_STATION_ATTEMPTS) break
                for (kind in listOf("R", "S")) {
                    attempts++
                    val body = try {
                        http.get(stationUrl(station, kind, hour))
                    } catch (e: IOException) {
                        return Result.Failed(str(R.string.ephemeris_store_no_connection_bkg, e.message ?: e.javaClass.simpleName))
                    } ?: continue
                    if (!looksLikeGzip(body)) continue
                    if (!store(cacheFile(name(station), hour), body, generation)) return Result.Outdated
                    return Result.Downloaded(name(station), body.size)
                }
            }
        }
        // None of the stations has published lately.
        return refreshWorldwide(nowMillis, generation)
    }

    private fun refreshWorldwide(nowMillis: Long, generation: Int): Result {
        val day = Math.floorDiv(nowMillis, DAY_MS)
        val newest = dir.listFiles()?.filter { it.name.startsWith(WORLD_PREFIX) }?.maxByOrNull { it.lastModified() }
        if (newest != null && nowMillis - newest.lastModified() < WORLDWIDE_MAX_AGE_MS && newest.name.contains(dayTag(day))) {
            return Result.UpToDate("worldwide")
        }
        val body = try {
            http.get(worldwideUrl(day)) ?: http.get(worldwideUrl(day - 1))
        } catch (e: IOException) {
            return Result.Failed(str(R.string.ephemeris_store_no_connection_bkg, e.message ?: e.javaClass.simpleName))
        } ?: return Result.Failed(str(R.string.ephemeris_store_bkg_has_no_data_right))
        if (!looksLikeGzip(body)) return Result.Failed(str(R.string.ephemeris_store_bkg_sent_something_unexpected))
        val file = File(dir, "$WORLD_PREFIX${dayTag(day)}.rnx.gz")
        if (!store(file, body, generation, nowMillis)) return Result.Outdated
        return Result.Downloaded("worldwide", body.size)
    }

    /** All records of the cached files (parsed once per set of files). */
    @Synchronized
    fun records(): List<NavRecord> {
        val files = dir.listFiles()?.filter { it.name.endsWith(".rnx.gz") }?.sortedBy { it.name }.orEmpty()
        val key = files.joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }
        if (key == cachedKey) return cachedRecords
        val records = files.flatMap { file ->
            try {
                val text = file.inputStream().use { raw ->
                    GZIPInputStream(raw).use { String(readLimited(it, MAX_TEXT_BYTES), Charsets.US_ASCII) }
                }
                RinexNav.parse(text)
            } catch (_: IOException) {
                file.delete() // truncated or corrupt: fetch again next time
                emptyList()
            }
        }
        cachedKey = key
        cachedRecords = records
        return records
    }

    /** When the newest file was stored, or null if there is none. */
    fun newestFileMillis(): Long? = dir.listFiles()?.filter { it.name.endsWith(".rnx.gz") }?.maxOfOrNull { it.lastModified() }

    /** The station of the newest file ("WTZR00DEU"), "worldwide", or null if there is none. */
    fun newestSource(): String? = dir.listFiles()?.filter { it.name.endsWith(".rnx.gz") }?.maxByOrNull { it.lastModified() }
        ?.name?.let { if (it.startsWith(WORLD_PREFIX)) "worldwide" else it.substringBefore('_') }

    @Synchronized
    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        cachedKey = null
        cachedRecords = emptyList()
        generation++
    }

    /** False if the store was cleared since [expected]: then nothing is written. */
    @Synchronized
    private fun store(file: File, body: ByteArray, expected: Int, modifiedMillis: Long? = null): Boolean {
        if (generation != expected) return false
        write(file, body)
        modifiedMillis?.let(file::setLastModified)
        return true
    }

    private fun prune(nowMillis: Long) {
        dir.listFiles()?.forEach { file ->
            if (nowMillis - file.lastModified() > KEEP_MS || file.name.endsWith(".tmp")) file.delete()
        }
    }

    private fun write(file: File, body: ByteArray) {
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(body)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException(str(R.string.ephemeris_store_cant_store, file.name))
        }
    }

    private fun cacheFile(source: String, hour: Long): File = File(dir, "${source}_${hourTag(hour)}.rnx.gz")

    companion object {
        private const val BASE = "https://igs.bkg.bund.de/root_ftp"
        private const val HOUR_MS = 3_600_000L
        private const val DAY_MS = 86_400_000L
        private const val KEEP_MS = 8 * HOUR_MS
        private const val WORLDWIDE_MAX_AGE_MS = 50 * 60_000L
        private const val WORLD_PREFIX = "WORLD_"
        private const val MAX_STATION_ATTEMPTS = 8
        const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024
        private const val MAX_TEXT_BYTES = 40 * 1024 * 1024

        private fun name(station: String) = station.substringAfter('/')

        /** e.g. IGS/WTZR00DEU, hour → .../IGS/nrt/355/03/WTZR00DEU_R_20263550300_01H_MN.rnx.gz */
        internal fun stationUrl(station: String, kind: String, hour: Long): String {
            val (year, doy) = yearAndDay(Math.floorDiv(hour, 24L))
            val hh = Math.floorMod(hour, 24L).toString().padStart(2, '0')
            val ddd = doy.toString().padStart(3, '0')
            val network = station.substringBefore('/')
            return "$BASE/$network/nrt/$ddd/$hh/${name(station)}_${kind}_$year$ddd${hh}00_01H_MN.rnx.gz"
        }

        internal fun worldwideUrl(day: Long): String {
            val (year, doy) = yearAndDay(day)
            val ddd = doy.toString().padStart(3, '0')
            return "$BASE/IGS/BRDC/$year/$ddd/BRDC00WRD_S_$year${ddd}0000_01D_MN.rnx.gz"
        }

        private fun hourTag(hour: Long): String {
            val (year, doy) = yearAndDay(Math.floorDiv(hour, 24L))
            return "$year${doy.toString().padStart(3, '0')}_${Math.floorMod(hour, 24L).toString().padStart(2, '0')}"
        }

        private fun dayTag(day: Long): String {
            val (year, doy) = yearAndDay(day)
            return "$year${doy.toString().padStart(3, '0')}"
        }

        /** Year and day of year (1-based) of a day number counted from 1970-01-01. */
        internal fun yearAndDay(day: Long): Pair<Int, Int> {
            var year = 1970 + (day / 365).toInt()
            while (civilDays(year, 1, 1) > day) year--
            while (civilDays(year + 1, 1, 1) <= day) year++
            return year to (day - civilDays(year, 1, 1)).toInt() + 1
        }

        private fun looksLikeGzip(body: ByteArray) =
            body.size > 18 && body[0] == 0x1F.toByte() && body[1] == 0x8B.toByte()

        private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > limit) throw IOException(str(R.string.ephemeris_store_too_large))
            }
            return out.toByteArray()
        }
    }
}
