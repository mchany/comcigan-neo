package io.github.mchany.comciganneo.comcigan

import io.github.mchany.comciganneo.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.nio.charset.Charset
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.concurrent.TimeUnit

private val COMCIGAN_POST_MEDIA_TYPE = "text/plain; charset=UTF-8".toMediaType()

class ComciganRequestRejected : IOException("자료 조회 요청이 거부됐어요. (403)")
class ComciganRateLimited : IOException("조회 요청이 너무 많아요. 잠시 후 다시 시도해 주세요. (429)")
class ComciganHttpException(val statusCode: Int) : IOException("서버 연결에 실패했어요. ($statusCode)")
class ComciganResponseException(message: String) : IOException(message)

class ComciganClient internal constructor(
    private val baseUrl: String, private val http: OkHttpClient, private val today: () -> LocalDate = ::schoolToday,
) {
    constructor() : this("http://comci.net:4082", OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false).build())
    private val lock = Mutex()
    private var cachedCodes: Pair<Long, ServiceCodes>? = null
    /**
     * 역할: 서비스 페이지 또는 조회 요청을 보내고 지정한 문자셋으로 응답을 읽는다.
     * 입력: 요청 경로와 선택적 POST 본문, 응답 문자셋, 선택적 요청 토큰.
     * 출력: 응답 문자열.
     */
    private fun execute(lookup: ComciganRequest, charset: Charset, token: HourRequestToken? = null): String {
        val request = Request.Builder().url(baseUrl + lookup.path)
            .header("User-Agent", "Mozilla/5.0 ComciganNeo/0.1 (Android)")
            .apply {
                token?.let { header("X-Hour-Token", it.headerValue()) }
                lookup.body?.let { post(it.toRequestBody(COMCIGAN_POST_MEDIA_TYPE)) }
            }.build()
        return http.newCall(request).execute().use { response ->
            if (response.code == 403) throw ComciganRequestRejected()
            if (response.code == 429) throw ComciganRateLimited()
            if (!response.isSuccessful) throw ComciganHttpException(response.code)
            val bytes = response.body?.bytes() ?: throw ComciganResponseException("서버 응답이 비어 있어요.")
            if (bytes.size > 16 * 1024 * 1024) throw ComciganResponseException("서버 응답이 너무 커요.")
            bytes.toString(charset)
        }
    }
    /**
     * 역할: 서버 서비스 코드를 조회하거나 캐시된 코드를 반환한다.
     * 입력: 없음.
     * 출력: ServiceCodes 값.
     */
    private suspend fun codes(): ServiceCodes = lock.withLock {
        cachedCodes?.takeIf { System.currentTimeMillis() - it.first < 3_600_000 }?.second
            ?: ComciganParser.serviceCodes(execute(ComciganRequest("/st"), Charset.forName("MS949"))).also {
                cachedCodes = System.currentTimeMillis() to it
            }
    }
    private suspend fun <T> withCodes(block: (ServiceCodes) -> T): T {
        repeat(2) { attempt ->
            val current = codes()
            try { return block(current) }
            catch (e: Exception) {
                if (e !is StructureChanged && e !is ComciganRequestRejected && e !is TimetablePeriodChanged) throw e
                // Re-read a rotated page or rejected/expired credential at most once. Never retry 429.
                lock.withLock { if (cachedCodes?.second == current) cachedCodes = null }
                if (attempt == 1) throw e
            }
        }
        error("Unreachable retry state")
    }
    /**
     * 역할: 검색어에 맞는 학교 목록을 조회한다.
     * 입력: query: String.
     * 출력: List<School> 값.
     */
    suspend fun searchSchools(query: String): List<School> = withContext(Dispatchers.IO) {
        require(query.trim().length >= 2) { "학교 이름을 두 글자 이상 입력해 주세요." }
        withCodes { codes ->
            ComciganParser.schools(execute(codes.searchRequest(query.trim()), Charsets.UTF_8, codes.requestToken), codes)
        }
    }
    /**
     * 역할: 제한 시간 안에 외부 자료를 조회한다.
     * 입력: selection: ClassSelection, week: Int.
     * 출력: TimetableSnapshot 값.
     */
    suspend fun fetch(selection: ClassSelection, week: Int): TimetableSnapshot {
        require(week in 0..1)
        return fetchPeriod(selection) { _, _ -> week }
    }

    suspend fun fetchForDate(selection: ClassSelection, target: LocalDate): TimetableSnapshot {
        val start = weekStart(target).toString()
        val snapshot = fetchPeriod(selection) { initial, today ->
            if (initial.publishedWeeks.isEmpty()) {
                if (initial.weekStart >= start) 0 else 1
            } else {
                initial.publishedWeekStarts(today).indexOf(start).takeIf { it >= 0 }
                    ?: throw TimetableUnavailable(UnpublishedEvidence.CATALOG_ABSENT)
            }
        }
        if (snapshot.weekStart != start) throw TimetableUnavailable(UnpublishedEvidence.CATALOG_ABSENT)
        return snapshot
    }

    private suspend fun fetchPeriod(
        selection: ClassSelection, selectWeek: (TimetableSnapshot, LocalDate) -> Int,
    ): TimetableSnapshot = withContext(Dispatchers.IO) {
        withCodes { codes ->
            val date = today()
            fun read(request: Int) = ComciganParser.timetable(
                execute(codes.timetableRequest(selection.school.code, request), Charsets.UTF_8, codes.requestToken),
                codes, selection, System.currentTimeMillis())
            // Request 1 is the official school's initial load. Discover its date/selector catalog afresh.
            val initial = read(1)
            val week = selectWeek(initial, date)
            val result = if (initial.publishedWeeks.isEmpty()) {
                readObservedPeriod(initial, week, date, ::read)
            } else {
                readPublishedPeriod(initial, week, date, ::read)
            }
            if (today() != date) throw TimetablePeriodChanged()
            result
        }
    }

    private fun readPublishedPeriod(
        initial: TimetableSnapshot, week: Int, date: LocalDate, read: (Int) -> TimetableSnapshot,
    ): TimetableSnapshot {
        val start = initial.publishedWeekStarts(date).getOrNull(week)
            ?: throw TimetableUnavailable(UnpublishedEvidence.CATALOG_ABSENT)
        val period = initial.publishedWeeks.single { it.start == start }
        val result = if (period.request == 1) initial else read(period.request)
        if (result.weekStart != period.start) throw TimetablePeriodChanged()
        if (result.publishedWeeks.isEmpty()) return result.copy(publishedWeeks = initial.publishedWeeks)
        if (period !in result.publishedWeeks || !result.matchesPublishedWeek(week, date)) {
            throw TimetablePeriodChanged()
        }
        return result
    }

    private fun readObservedPeriod(
        initial: TimetableSnapshot, week: Int, date: LocalDate, read: (Int) -> TimetableSnapshot,
    ): TimetableSnapshot {
        val firstStart = LocalDate.parse(initial.weekStart)
        if (firstStart.dayOfWeek != DayOfWeek.MONDAY || firstStart < weekStart(date)) {
            throw TimetablePeriodChanged()
        }
        val first = PublishedTimetableWeek(1, initial.weekStart)
        // The newest snapshot supplies both cache slots. Preserve the second slot when it can be verified.
        val second = try {
            readObservedSecondPeriod(first, date, read)
        } catch (error: Exception) {
            if (week == 1 || (error !is IOException && error !is TimetableUnavailable &&
                    error !is StructureChanged && error !is TimetablePeriodChanged)) {
                throw error
            }
            return initial.copy(publishedWeeks = listOf(first))
        }
        return if (week == 1) second else initial.copy(publishedWeeks = second.publishedWeeks)
    }

    private fun readObservedSecondPeriod(
        first: PublishedTimetableWeek, date: LocalDate, read: (Int) -> TimetableSnapshot,
    ): TimetableSnapshot {
        val result = read(2)
        val secondStart = LocalDate.parse(result.weekStart)
        if (secondStart.dayOfWeek != DayOfWeek.MONDAY || secondStart <= LocalDate.parse(first.start)) {
            throw TimetablePeriodChanged()
        }
        val observed = listOf(first, PublishedTimetableWeek(2, result.weekStart))
        if (result.publishedWeeks.isEmpty()) return result.copy(publishedWeeks = observed)
        if (!result.publishedWeeks.containsAll(observed) || result.publishedWeekStarts(date) != observed.map { it.start }) {
            throw TimetablePeriodChanged()
        }
        return result
    }
}
