package com.example.data.scraper

import com.example.data.model.StudentResult
import com.example.data.model.SubjectResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.util.concurrent.TimeUnit

object RgpvScraper {

    private const val NO_RESULT_MESSAGE =
        "Could not get your result from the RGPV portal. It may be unreachable, ask for a CAPTCHA, " +
            "or have no result for this roll number and semester. Check the official site, " +
            "or paste the result page's HTML below."
    private const val NOT_AVAILABLE = "Not available"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    const val RGPV_BE_RSLT_URL = "https://result.rgpv.ac.in/result/BErslt.aspx"
    const val RGPV_BE_RSLT_HTTP_URL = "http://result.rgpv.ac.in/result/BErslt.aspx"
    const val RGPV_BE_GRADING_URL = "http://result.rgpv.ac.in/Result/BEGradingResult.aspx"

    /**
     * Fetches a result from https://result.rgpv.ac.in/result/BErslt.aspx.
     * Fails when the portal does not return one; it never makes one up.
     */
    suspend fun fetchResult(
        rollNo: String,
        semester: String,
        program: String = "Grading"
    ): Result<StudentResult> = withContext(Dispatchers.IO) {
        val cleanRoll = rollNo.trim().uppercase()
        if (cleanRoll.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Please enter a valid Enrollment/Roll Number"))
        }

        try {
            // 1. Primary Live Target: https://result.rgpv.ac.in/result/BErslt.aspx (ASP.NET WebForm)
            val initialGet = Request.Builder()
                .url(RGPV_BE_RSLT_URL)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()

            var viewState = ""
            var eventValidation = ""
            var viewStateGenerator = ""
            var sessionCookie = ""

            try {
                val initResponse = client.newCall(initialGet).execute()
                val setCookie = initResponse.header("Set-Cookie")
                if (!setCookie.isNullOrEmpty()) {
                    sessionCookie = setCookie.split(";").firstOrNull() ?: ""
                }
                val initHtml = initResponse.body?.string() ?: ""
                if (initHtml.isNotEmpty()) {
                    val initDoc = Jsoup.parse(initHtml)
                    viewState = initDoc.select("input[name=__VIEWSTATE]").`val`()
                    eventValidation = initDoc.select("input[name=__EVENTVALIDATION]").`val`()
                    viewStateGenerator = initDoc.select("input[name=__VIEWSTATEGENERATOR]").`val`()
                }
            } catch (_: Exception) {
                // Initial GET failed or timed out, will proceed with fallback queries
            }

            // If we got viewstate, attempt ASP.NET POST to BErslt.aspx
            if (viewState.isNotEmpty()) {
                val formBodyBuilder = FormBody.Builder()
                    .add("__VIEWSTATE", viewState)
                    .add("ctl00\$ContentPlaceHolder1\$txtRollNo", cleanRoll)
                    .add("ctl00\$ContentPlaceHolder1\$drpSemester", semester)
                    .add("ctl00\$ContentPlaceHolder1\$btnviewresult", "View Result")
                    .add("txtRollNo", cleanRoll)
                    .add("drpSemester", semester)
                    .add("btnviewresult", "View Result")

                if (eventValidation.isNotEmpty()) {
                    formBodyBuilder.add("__EVENTVALIDATION", eventValidation)
                }
                if (viewStateGenerator.isNotEmpty()) {
                    formBodyBuilder.add("__VIEWSTATEGENERATOR", viewStateGenerator)
                }

                val postRequestBuilder = Request.Builder()
                    .url(RGPV_BE_RSLT_URL)
                    .post(formBodyBuilder.build())
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                    .header("Referer", RGPV_BE_RSLT_URL)

                if (sessionCookie.isNotEmpty()) {
                    postRequestBuilder.header("Cookie", sessionCookie)
                }

                val postResponse = client.newCall(postRequestBuilder.build()).execute()
                val postHtml = postResponse.body?.string() ?: ""

                if (postHtml.isNotEmpty() && (postHtml.contains("lblStudentName", ignoreCase = true) || postHtml.contains("GrdResult", ignoreCase = true) || postHtml.contains("SGPA", ignoreCase = true))) {
                    val parsed = parseHtmlResult(postHtml, semester, RGPV_BE_RSLT_URL)
                    if (parsed != null && parsed.subjects.isNotEmpty()) {
                        return@withContext Result.success(parsed)
                    }
                }
            }

            // 2. Direct query string fallback on BErslt.aspx
            val getRequestBeRslt = Request.Builder()
                .url("$RGPV_BE_RSLT_URL?RollNo=$cleanRoll&Sem=$semester")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()

            val getResponseBe = client.newCall(getRequestBeRslt).execute()
            val getHtmlBe = getResponseBe.body?.string() ?: ""

            if (getHtmlBe.isNotEmpty() && (getHtmlBe.contains("lblStudentName", ignoreCase = true) || getHtmlBe.contains("GrdResult", ignoreCase = true) || getHtmlBe.contains("SGPA", ignoreCase = true))) {
                val parsed = parseHtmlResult(getHtmlBe, semester, RGPV_BE_RSLT_URL)
                if (parsed != null && parsed.subjects.isNotEmpty()) {
                    return@withContext Result.success(parsed)
                }
            }

            // 3. Fallback to BEGradingResult.aspx endpoint
            val legacyRequest = Request.Builder()
                .url("$RGPV_BE_GRADING_URL?radLstProgram=$program&RollNo=$cleanRoll&Sem=$semester")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .build()

            val legacyResponse = client.newCall(legacyRequest).execute()
            val legacyHtml = legacyResponse.body?.string() ?: ""

            if (legacyHtml.isNotEmpty() && (legacyHtml.contains("lblStudentName", ignoreCase = true) || legacyHtml.contains("GrdResult", ignoreCase = true) || legacyHtml.contains("SGPA", ignoreCase = true))) {
                val parsed = parseHtmlResult(legacyHtml, semester, RGPV_BE_GRADING_URL)
                if (parsed != null && parsed.subjects.isNotEmpty()) {
                    return@withContext Result.success(parsed)
                }
            }

            Result.failure(IllegalStateException(NO_RESULT_MESSAGE))
        } catch (e: Exception) {
            // Network timeout or blocked connection to RGPV portal
            Result.failure(IllegalStateException(NO_RESULT_MESSAGE, e))
        }
    }

    /**
     * Parses real RGPV ASP.NET HTML output from https://result.rgpv.ac.in/result/BErslt.aspx
     */
    fun parseHtmlResult(
        html: String,
        fallbackSem: String = "6",
        sourceUrl: String = RGPV_BE_RSLT_URL
    ): StudentResult? {
        return try {
            val doc: Document = Jsoup.parse(html)

            var name = doc.select("#ctl00_ContentPlaceHolder1_lblStudentName, span[id*='StudentName'], span[id*='lblName'], span[id*='lblCandName']").text().trim()
            var rollNo = doc.select("#ctl00_ContentPlaceHolder1_lblRollNo, span[id*='RollNo'], span[id*='Enrollment']").text().trim()
            var fatherName = doc.select("#ctl00_ContentPlaceHolder1_lblFatherName, span[id*='FatherName'], span[id*='lblFather']").text().trim()
            var institute = doc.select("#ctl00_ContentPlaceHolder1_lblInstitute, span[id*='Institute'], span[id*='lblCollege']").text().trim()
            var branch = doc.select("#ctl00_ContentPlaceHolder1_lblBranch, span[id*='Branch']").text().trim()
            var sem = doc.select("#ctl00_ContentPlaceHolder1_lblSemester, span[id*='Semester'], span[id*='lblSem']").text().trim()
            var sgpaStr = doc.select("#ctl00_ContentPlaceHolder1_lblSGPA, span[id*='SGPA'], span[id*='lblSgpa']").text().trim()
            var cgpaStr = doc.select("#ctl00_ContentPlaceHolder1_lblCGPA, span[id*='CGPA'], span[id*='lblCgpa']").text().trim()
            var statusStr = doc.select("#ctl00_ContentPlaceHolder1_lblResult, span[id*='Result'], span[id*='lblStatus']").text().trim()

            // The page must identify the student and state the outcome. Nothing is filled in by guesswork.
            if (name.isEmpty() || rollNo.isEmpty() || statusStr.isEmpty()) return null
            val sgpa = sgpaStr.toDoubleOrNull() ?: return null
            val cgpa = cgpaStr.toDoubleOrNull() ?: return null

            if (sem.isEmpty()) sem = fallbackSem
            if (fatherName.isEmpty()) fatherName = NOT_AVAILABLE
            if (institute.isEmpty()) institute = NOT_AVAILABLE
            if (branch.isEmpty()) branch = NOT_AVAILABLE

            val subjects = mutableListOf<SubjectResult>()

            // Find table containing grades (id GrdResult or table with th containing subject)
            val resultTable = doc.select("table[id*='GrdResult'], table[id*='ResultGrid']").first()
                ?: doc.select("table:has(th:contains(Subject), td:contains(CS), td:contains(IT), td:contains(EC))").first()

            if (resultTable != null) {
                val rows = resultTable.select("tr")
                for (row in rows) {
                    val cols = row.select("td")
                    if (cols.size >= 4) {
                        val subCode = cols[0].text().trim()
                        val subName = cols[1].text().trim()
                        val thGrade = cols[2].text().trim()
                        val prGrade = cols[3].text().trim()
                        val totalGrade = if (cols.size > 4) cols[4].text().trim() else thGrade
                        val credits = cols.getOrNull(5)?.text()?.trim()?.toIntOrNull() ?: 0
                        val gradePoint = calculateGradePoint(totalGrade)

                        if (subCode.isNotEmpty() && !subCode.equals("Subject Code", ignoreCase = true)) {
                            subjects.add(
                                SubjectResult(
                                    subjectCode = subCode,
                                    subjectName = subName,
                                    theoryGrade = thGrade,
                                    practicalGrade = prGrade,
                                    totalGrade = totalGrade,
                                    credits = credits,
                                    gradePoint = gradePoint,
                                    status = if (totalGrade == "F" || totalGrade == "ABS") "Fail" else "Pass"
                                )
                            )
                        }
                    }
                }
            }

            if (subjects.isEmpty()) return null

            val totalCredits = subjects.sumOf { it.credits }

            StudentResult(
                rollNo = rollNo,
                studentName = name,
                fatherName = fatherName,
                course = "B.Tech. (Bachelor of Technology)",
                branch = branch,
                institute = institute,
                semester = sem,
                examSession = NOT_AVAILABLE,
                sgpa = sgpa,
                cgpa = cgpa,
                resultStatus = statusStr,
                totalCredits = totalCredits,
                subjects = subjects,
                portalSource = sourceUrl
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun calculateGradePoint(grade: String): Int {
        return when (grade.uppercase()) {
            "A+" -> 10
            "A" -> 9
            "B+" -> 8
            "B" -> 7
            "C+" -> 6
            "C" -> 5
            "D" -> 4
            else -> 0
        }
    }
}
