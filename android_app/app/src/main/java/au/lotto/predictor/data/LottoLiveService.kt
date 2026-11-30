package au.lotto.predictor.data

import au.lotto.predictor.domain.DrawRecord
import au.lotto.predictor.domain.GameType
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId

/**
 * Fetches incremental weekly and daily draw results over HTTPS
 * and downloads nightly cloud sweep JSON updates.
 */
class LottoLiveService {

    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36"
        private val ROW_REGEX = Regex("<tr[^>]*>(.*?)</tr>", RegexOption.DOT_MATCHES_ALL)
        private val CELL_REGEX = Regex("<td[^>]*>(.*?)</td>", RegexOption.DOT_MATCHES_ALL)
        private val TAG_REGEX = Regex("<[^>]+>")
        private val INT_REGEX = Regex("\\d+")
        private val DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        private val PB_NET_BLOCK_REGEX = Regex(
            "<a[^>]+href=[\"'][^\"']*results/(\\d{4}-\\d{2}-\\d{2})[^\"']*[\"'][^>]*>(.*?)</a>",
            RegexOption.DOT_MATCHES_ALL
        )
        private val PB_NET_NUM_REGEX = Regex(">(\\d{1,2})<")
    }

    fun fetchNewDraws(
        game: GameType,
        knownMaxDraw: Int,
        knownMaxDateIso: String = "",
        maxPages: Int = 5
    ): List<DrawRecord> {
        val collected = mutableListOf<DrawRecord>()
        var anyLottolyzerPageFetched = false
        for (page in 1..maxPages) {
            val url = "https://en.lottolyzer.com/history/australia/${game.slug}/page/$page/per-page/50/summary-view"
            val html = runCatching { httpGet(url) }.getOrNull() ?: break
            val pageRows = parseLottolyzerPage(html, game)
            if (pageRows.isEmpty()) break
            anyLottolyzerPageFetched = true
            val newer = pageRows.filter {
                it.drawNumber > knownMaxDraw && (knownMaxDateIso.isEmpty() || it.drawDate > knownMaxDateIso)
            }
            collected.addAll(newer)
            val pageMin = pageRows.minOf { it.drawNumber }
            if (pageMin <= knownMaxDraw) break
        }
        // Only fall back to secondary archive if Lottolyzer is unreachable (never when up to date)
        if (!anyLottolyzerPageFetched && game == GameType.POWERBALL && knownMaxDateIso.isNotEmpty()) {
            val fallback = fetchPowerballNetRecent(knownMaxDraw, knownMaxDateIso)
            collected.addAll(fallback)
        }
        return collected.distinctBy { it.drawNumber }.distinctBy { it.drawDate }.sortedBy { it.drawNumber }
    }

    fun fetchCloudFeedJson(feedUrl: String): String? {
        if (feedUrl.isBlank()) return null
        val sep = if ('?' in feedUrl) "&" else "?"
        val bustedUrl = "$feedUrl${sep}cb=${System.currentTimeMillis() / 60_000L}"
        return runCatching { httpGet(bustedUrl) }.getOrNull()
    }

    fun parseLottolyzerPage(htmlText: String, game: GameType): List<DrawRecord> {
        val out = mutableListOf<DrawRecord>()
        for (rowMatch in ROW_REGEX.findAll(htmlText)) {
            val rowHtml = rowMatch.groupValues[1]
            val rawCells = CELL_REGEX.findAll(rowHtml).map {
                unescapeHtml(TAG_REGEX.replace(it.groupValues[1], "")).trim()
            }.toList()
            if (rawCells.size < 4) continue
            val drawNum = rawCells[0].toIntOrNull() ?: continue
            val drawDate = rawCells[1].trim()
            if (!DATE_REGEX.matches(drawDate)) continue
            val main = INT_REGEX.findAll(rawCells[2]).mapNotNull { it.value.toIntOrNull() }.sorted().toList()
            if (main.size != game.mainCount || main.toSet().size != game.mainCount) continue
            if (main.any { it !in 1..game.mainMax }) continue

            if (game.pbMax != null) {
                val pb = INT_REGEX.find(rawCells[3])?.value?.toIntOrNull() ?: continue
                if (pb !in 1..game.pbMax) continue
                out.add(DrawRecord(drawNum, drawDate, main, emptyList(), pb))
            } else {
                val supp = INT_REGEX.findAll(rawCells[3]).mapNotNull { it.value.toIntOrNull() }.sorted().toList()
                if (supp.size != game.suppCount || supp.any { it !in 1..game.mainMax }) continue
                if ((main + supp).toSet().size != game.mainCount + game.suppCount) continue
                out.add(DrawRecord(drawNum, drawDate, main, supp, null))
            }
        }
        return out
    }

    fun parsePowerballNetArchive(
        html: String,
        knownMaxDraw: Int,
        knownMaxDateIso: String
    ): List<DrawRecord> {
        if (knownMaxDateIso.isBlank()) return emptyList()
        val parsed = linkedMapOf<String, DrawRecord>()
        val candidates = PB_NET_BLOCK_REGEX.findAll(html).toList()
            .filter { it.groupValues[1] > knownMaxDateIso }
            .sortedBy { it.groupValues[1] }

        var syntheticDraw = knownMaxDraw
        for (m in candidates) {
            val dateStr = m.groupValues[1]
            if (parsed.containsKey(dateStr)) continue
            val nums = PB_NET_NUM_REGEX.findAll(m.groupValues[2]).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
            if (nums.size >= 8) {
                val main = nums.take(7).sorted()
                val pb = nums[7]
                if (main.toSet().size == 7 && main.all { it in 1..35 } && pb in 1..20) {
                    syntheticDraw += 1
                    parsed[dateStr] = DrawRecord(syntheticDraw, dateStr, main, emptyList(), pb)
                }
            }
        }
        return parsed.values.toList()
    }

    private fun fetchPowerballNetRecent(knownMaxDraw: Int, knownMaxDateIso: String): List<DrawRecord> {
        val sydneyToday = LocalDate.now(ZoneId.of("Australia/Sydney"))
        val years = if (sydneyToday.monthValue == 1 && sydneyToday.dayOfMonth <= 10) {
            listOf(sydneyToday.year - 1, sydneyToday.year)
        } else {
            listOf(sydneyToday.year)
        }
        val merged = linkedMapOf<Int, DrawRecord>()
        for (yr in years) {
            val url = "https://www.powerball.net/australia/archive/$yr"
            val html = runCatching { httpGet(url) }.getOrNull() ?: continue
            val batch = parsePowerballNetArchive(
                html,
                knownMaxDraw + merged.size,
                merged.values.lastOrNull()?.drawDate ?: knownMaxDateIso
            )
            for (rec in batch) {
                merged[rec.drawNumber] = rec
            }
        }
        return merged.values.toList()
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "text/html,application/xhtml+xml")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode} for $urlStr")
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun unescapeHtml(s: String): String =
        s.replace("&amp;", "&").replace("&nbsp;", " ").replace("&#39;", "'").replace("&quot;", "\"")
}
