// File Path: app/src/main/java/example/lotto/ui/analysis/LatestDrawFallback.kt
package com.kimro.ai.lotto.ui.analysis

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 예비 출처(visionary153/lotto-api)에서 최신 회차를 받아온다.
 * 필드 이름이 smok95와 다르다: round / bonus (smok95는 draw_no / bonus_no)
 */
private suspend fun fetchLatestDrawFromBackup(): LatestDrawResult {
    return withContext(Dispatchers.IO) {
        val url = "https://visionary153.github.io/lotto-api/results/latest.json?t=${System.currentTimeMillis()}"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            val obj = JSONObject(text)
            val arr = obj.getJSONArray("numbers")
            val nums = (0 until arr.length()).map { arr.getInt(it) }
            require(nums.size == 6 && nums.all { it in 1..45 }) { "invalid numbers" }
            LatestDrawResult(
                drawNo = obj.getInt("round"),
                numbers = nums,
                bonusNo = obj.optInt("bonus", -1),
                date = obj.optString("date", "").take(10)
            )
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * 기존 출처(smok95)와 예비 출처를 동시에 받아서 회차가 더 높은 쪽을 쓴다.
 * 한쪽이 실패하거나 늦어도 다른 쪽으로 표시되고, 둘 다 실패하면 예외를 던진다.
 */
suspend fun fetchLatestDrawWithFallback(): LatestDrawResult = coroutineScope {
    val primaryJob = async {
        try { fetchLatestDraw() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }
    val backupJob = async {
        try { fetchLatestDrawFromBackup() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }
    val primary = primaryJob.await()
    val backup = backupJob.await()
    when {
        primary == null && backup == null -> throw IllegalStateException("latest draw unavailable")
        primary == null -> backup!!
        backup == null -> primary
        backup.drawNo > primary.drawNo -> backup
        else -> primary
    }
}

/**
 * 전체 회차 목록(all.json)이 최신 회차보다 한 회차 뒤처졌을 때, 예비 출처의 최신 회차를 끝에 붙인다.
 * - 목록의 마지막 회차 바로 다음 회차(+1)일 때만 붙인다 (중간이 비는 경우는 붙이지 않음)
 * - 예비 출처가 실패하거나 5초 안에 응답이 없으면 원래 목록을 그대로 돌려준다
 */
suspend fun appendBackupLatestIfNewer(draws: List<HistoricalDraw>): List<HistoricalDraw> {
    val maxNo = draws.maxOfOrNull { it.drawNo } ?: return draws
    val backup = try {
        withTimeoutOrNull(5000) { fetchLatestDrawFromBackup() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    } ?: return draws
    if (backup.drawNo != maxNo + 1) return draws
    return draws + HistoricalDraw(backup.drawNo, backup.numbers, backup.bonusNo, backup.date)
}
