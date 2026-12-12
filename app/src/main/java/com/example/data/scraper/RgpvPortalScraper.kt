package com.example.data.scraper

import com.example.data.model.NotificationCategory
import com.example.data.model.PortalConnectionStatus
import com.example.data.model.RgpvNotification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object RgpvPortalScraper {

    private const val RGPV_HOME_URL = "https://www.rgpv.ac.in/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /**
     * Fetches real live notifications and circulars directly from https://www.rgpv.ac.in/
     */
    suspend fun fetchPortalData(): Pair<List<RgpvNotification>, PortalConnectionStatus> = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        var httpCode = 0
        var isOnline = false

        val scrapedItems = mutableListOf<RgpvNotification>()

        try {
            val request = Request.Builder()
                .url(RGPV_HOME_URL)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()

            val response = client.newCall(request).execute()
            httpCode = response.code
            isOnline = response.isSuccessful

            val html = response.body?.string() ?: ""
            if (html.isNotEmpty()) {
                val doc: Document = Jsoup.parse(html, RGPV_HOME_URL)

                // 1. Scrape alerts / marquees / notice elements
                val elements = doc.select(
                    "marquee a, .marquee a, table[id*='Notice'] a, table[id*='Alert'] a, " +
                            "div[id*='Notice'] a, div[id*='Alert'] a, .news-ticker a, ul[id*='news'] li a, " +
                            "a[href*='Upload/'], a[href*='Notification'], a[href*='circular']"
                )

                var index = 1
                for (el in elements) {
                    val title = el.text().trim()
                    val rawHref = el.attr("abs:href").ifEmpty { el.attr("href") }
                    // Notices on the home page are ASP.NET postbacks with no address of their own, so open the home page
                    val href = when {
                        rawHref.startsWith("http") -> rawHref
                        rawHref.startsWith("javascript:") || rawHref.startsWith("#") -> RGPV_HOME_URL
                        else -> "$RGPV_HOME_URL$rawHref"
                    }

                    if (title.length > 5 && !title.equals("read more", ignoreCase = true) && !title.equals("click here", ignoreCase = true)) {
                        val category = categorizeNotification(title)
                        scrapedItems.add(
                            RgpvNotification(
                                id = "live_$index",
                                title = title,
                                date = "", // the home page does not give a publication date
                                category = category,
                                link = href,
                                isNew = el.parent()?.selectFirst("img[alt=New]") != null,
                                summary = "Live notice scraped directly from RGPV portal ($RGPV_HOME_URL)"
                            )
                        )
                        index++
                    }
                }
            }
        } catch (e: Exception) {
            // In case of timeout or SSL network block in certain sandbox environments
            httpCode = 0
            isOnline = false
        }

        val elapsed = System.currentTimeMillis() - startTime
        val nowFormatted = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date())

        // Only what was actually read from the site; nothing is added when it cannot be reached
        val notices = scrapedItems.distinctBy { it.title.lowercase() }

        val status = PortalConnectionStatus(
            url = RGPV_HOME_URL,
            isOnline = isOnline,
            httpCode = httpCode,
            responseTimeMs = elapsed,
            lastFetchedAt = nowFormatted,
            itemsCount = notices.size
        )

        Pair(notices, status)
    }

    private fun categorizeNotification(text: String): NotificationCategory {
        val lower = text.lowercase()
        return when {
            lower.contains("result") || lower.contains("exam") || lower.contains("revaluation") ||
                    lower.contains("grade") || lower.contains("atkt") || lower.contains("marksheet") ->
                NotificationCategory.EXAMINATION

            lower.contains("timetable") || lower.contains("time table") || lower.contains("academic") ||
                    lower.contains("calendar") || lower.contains("semester") || lower.contains("syllabus") ->
                NotificationCategory.ACADEMIC

            lower.contains("admission") || lower.contains("counselling") || lower.contains("clc") ||
                    lower.contains("gate") || lower.contains("phd") || lower.contains("m.tech") || lower.contains("b.tech") ->
                NotificationCategory.ADMISSION

            else -> NotificationCategory.GENERAL
        }
    }
}
