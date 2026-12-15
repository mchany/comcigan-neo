package io.github.mchany.comciganneo.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import androidx.room.withTransaction
import io.github.mchany.comciganneo.comcigan.*
import io.github.mchany.comciganneo.model.*
import io.github.mchany.comciganneo.neis.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.settings by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    produceMigrations = { listOf(AlarmPreferences) },
)

class AppRepository(context: Context, private val defaultNeisKey: String = "") {
    private val context = context.applicationContext
    private val database = Room.databaseBuilder(this.context, TimetableDatabase::class.java, "timetables.db")
        .addMigrations(Migration1To2).build()
    private val client = ComciganClient()
    private val json = Json { ignoreUnknownKeys = true }
    private val selectionKey = stringPreferencesKey("selection")
    private val themeKey = stringPreferencesKey("theme")
    private val dynamicKey = booleanPreferencesKey("dynamic_color")
    private val teachersKey = booleanPreferencesKey("show_teachers")
    private val mealSchoolsKey = stringPreferencesKey("meal_schools")
    private val initialSetupKey = booleanPreferencesKey("initial_setup_pending")
    private val notificationSetupKey = booleanPreferencesKey("notification_setup_pending")
    private val mealLock = Mutex()
    private val neisTransport = OkHttpNeisTransport()
    private val cacheEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val cacheChanges: SharedFlow<Unit> = cacheEvents.asSharedFlow()

    val preferences: Flow<AppPreferences> = this.context.settings.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }.map { data ->
        AppPreferences(
            selection = data[selectionKey]?.let { runCatching { json.decodeFromString<ClassSelection>(it) }.getOrNull() },
            themeMode = runCatching { ThemeMode.valueOf(data[themeKey].orEmpty()) }.getOrDefault(ThemeMode.SYSTEM),
            dynamicColor = data[dynamicKey] ?: true,
            showTeachers = data[teachersKey] ?: true,
            mealSchools = data[mealSchoolsKey]?.let {
                runCatching { json.decodeFromString<Map<String, NeisSchoolRef>>(it) }.getOrNull()
            } ?: emptyMap(),
            mealKeyConfigured = defaultNeisKey.isNotBlank(),
            initialSetupPending = data[initialSetupKey] ?: false,
            notificationSetupPending = data[notificationSetupKey] ?: (data[initialSetupKey] ?: false),
            alarms = AlarmPreferences.read(data),
            widgetPalette = runCatching { WidgetPalette.valueOf(data[stringPreferencesKey("widget_palette")].orEmpty()) }.getOrDefault(WidgetPalette.APP),
        )
    }
    /**
     * 역할: 선택한 학급을 저장하고 해당 주 시간표를 불러온다.
     * 입력: selection: ClassSelection.
     * 출력: 없음(Unit).
     */
    suspend fun select(selection: ClassSelection) {
        context.settings.edit { data ->
            val previous = data[selectionKey]?.let { runCatching { json.decodeFromString<ClassSelection>(it) }.getOrNull() }
            if (previous == null) {
                data[initialSetupKey] = true
                data[notificationSetupKey] = true
            }
            data[selectionKey] = json.encodeToString(selection)
        }
    }
    /**
     * 역할: 초기 급식 설정을 완료한다.
     * 입력: 없음.
     * 출력: 없음(Unit).
     */
    suspend fun finishMealSetup() {
        context.settings.edit { it[initialSetupKey] = false; it[notificationSetupKey] = true }
    }
    /**
     * 역할: 앱 초기 설정을 완료한다.
     * 입력: 없음.
     * 출력: 없음(Unit).
     */
    suspend fun finishInitialSetup() {
        context.settings.edit { it[initialSetupKey] = false; it[notificationSetupKey] = false }
    }
    /**
     * 역할: 급식 학교 초기 설정 상태를 저장한다.
     * 입력: 없음.
     * 출력: 없음(Unit).
     */
    suspend fun returnToMealSetup() { context.settings.edit { it[initialSetupKey] = true } }
    suspend fun saveAlarm(alarm: DailyAlarm, isNew: Boolean = true) {
        context.settings.edit { AlarmPreferences.save(it, alarm, isNew) }
    }

    suspend fun deleteAlarm(id: String) {
        context.settings.edit { AlarmPreferences.delete(it, id) }
    }

    suspend fun setAlarmEnabled(id: String, enabled: Boolean) {
        context.settings.edit { AlarmPreferences.setEnabled(it, id, enabled) }
    }

    suspend fun notificationDelivered(id: String, date: LocalDate): Boolean =
        AlarmPreferences.delivered(context.settings.data.first(), id, date)

    suspend fun markNotificationDelivered(id: String, date: LocalDate) {
        context.settings.edit { AlarmPreferences.markDelivered(it, id, date) }
    }
    /**
     * 역할: 앱 테마 설정을 저장한다.
     * 입력: mode: ThemeMode.
     * 출력: 없음(Unit).
     */
    suspend fun theme(mode: ThemeMode) { context.settings.edit { it[themeKey] = mode.name } }
    /**
     * 역할: 동적 색상 사용 설정을 저장한다.
     * 입력: enabled: Boolean.
     * 출력: 없음(Unit).
     */
    suspend fun dynamic(enabled: Boolean) { context.settings.edit { it[dynamicKey] = enabled } }
    /**
     * 역할: 교사 표시 설정을 저장한다.
     * 입력: enabled: Boolean.
     * 출력: 없음(Unit).
     */
    suspend fun teachers(enabled: Boolean) { context.settings.edit { it[teachersKey] = enabled } }
    /**
     * 역할: 위젯 색상 팔레트 설정을 저장한다.
     * 입력: palette: WidgetPalette.
     * 출력: 없음(Unit).
     */
    suspend fun widgetPalette(palette: WidgetPalette) { context.settings.edit { it[stringPreferencesKey("widget_palette")] = palette.name } }
    /**
     * 역할: 학교 검색어로 검색 결과를 조회한다.
     * 입력: query: String.
     * 출력: List<School> 값.
     */
    suspend fun search(query: String): List<School> = client.searchSchools(query)
    /**
     * 역할: 학교의 기본 학년과 반으로 시간표 미리보기 자료를 조회한다.
     * 입력: school: School.
     * 출력: TimetableSnapshot 값.
     */
    suspend fun preview(school: School): TimetableSnapshot = client.fetch(ClassSelection(school, 1, 1), 0)
    /**
     * 역할: 저장된 시간표 스냅샷을 조회한다.
     * 입력: selection: ClassSelection, week: Int.
     * 출력: TimetableSnapshot? 값.
     */
    suspend fun cached(selection: ClassSelection, week: Int): TimetableSnapshot? =
        cachedTimetableSnapshot(classSnapshots(selection), selection, week)

    private suspend fun classSnapshots(selection: ClassSelection): List<TimetableSnapshot> =
        database.snapshots().forClass(selection.school.code, selection.grade, selection.classNumber)
            .mapNotNull { runCatching { json.decodeFromString<TimetableSnapshot>(it.json) }.getOrNull() }
    /**
     * 역할: 시간표 자료를 새로 조회해 저장한다.
     * 입력: selection: ClassSelection, week: Int.
     * 출력: TimetableSnapshot 값.
     */
    suspend fun refresh(selection: ClassSelection, week: Int): TimetableSnapshot =
        saveSnapshot(selection, client.fetch(selection, week))

    suspend fun cachedForDate(selection: ClassSelection, date: LocalDate): TimetableSnapshot? {
        val today = schoolToday()
        if (date >= today) return cachedTimetableSnapshotForDate(classSnapshots(selection), selection, date, today)
        // Opening an older notification can show an archived period outside the current catalog.
        val start = weekStart(date).toString()
        val entity = database.snapshots().find(selection.school.code, selection.grade, selection.classNumber, start)
            ?: return null
        return runCatching { json.decodeFromString<TimetableSnapshot>(entity.json) }.getOrNull()
            ?.takeIf { it.selection == selection && it.weekStart == start }
    }

    suspend fun refreshForDate(selection: ClassSelection, date: LocalDate): TimetableSnapshot =
        saveSnapshot(selection, client.fetchForDate(selection, date))

    private suspend fun saveSnapshot(selection: ClassSelection, snapshot: TimetableSnapshot): TimetableSnapshot {
        database.snapshots().save(SnapshotEntity(selection.school.code, selection.grade, selection.classNumber,
            snapshot.weekStart, json.encodeToString(snapshot)))
        cacheEvents.tryEmit(Unit)
        return snapshot
    }
    /**
     * 역할: 급식 조회용 NEIS 클라이언트를 생성한다.
     * 입력: 없음.
     * 출력: NeisClient 값.
     */
    private fun mealClient(): NeisClient = NeisClient(defaultNeisKey, neisTransport)
    /**
     * 역할: 급식 학교 검색 결과를 불러온다.
     * 입력: query: String.
     * 출력: List<NeisSchoolRef> 값.
     */
    suspend fun searchMealSchools(query: String) = mealClient().searchSchools(query)
    /**
     * 역할: 시간표 학교에 연결할 급식 학교를 저장하거나 연결을 해제한다.
     * 입력: comciganCode: Int, school: NeisSchoolRef?.
     * 출력: 없음(Unit).
     */
    suspend fun setMealSchool(comciganCode: Int, school: NeisSchoolRef?) {
        context.settings.edit { data ->
            val schools = data[mealSchoolsKey]?.let {
                runCatching { json.decodeFromString<Map<String, NeisSchoolRef>>(it) }.getOrNull()
            }.orEmpty().toMutableMap()
            if (school == null) schools.remove(comciganCode.toString()) else schools[comciganCode.toString()] = school
            data[mealSchoolsKey] = json.encodeToString(schools)
            if (school != null) {
                if (data[initialSetupKey] == true) data[notificationSetupKey] = true
                data[initialSetupKey] = false
            }
        }
    }
    /**
     * 역할: 저장된 급식 스냅샷을 조회한다.
     * 입력: school: NeisSchoolRef, date: LocalDate.
     * 출력: MealSnapshot? 값.
     */
    suspend fun cachedMeals(school: NeisSchoolRef, date: LocalDate): MealSnapshot? =
        database.meals().find(school.officeCode, school.schoolCode, weekStart(date).toString())?.let {
            runCatching { json.decodeFromString<MealSnapshot>(it.json) }.getOrNull()
        }?.takeIf { it.school == school && it.weekStart == weekStart(date).toString() }
    /**
     * 역할: 급식 자료를 강제로 새로 조회한다.
     * 입력: school: NeisSchoolRef, date: LocalDate, force: Boolean.
     * 출력: MealSnapshot 값.
     */
    suspend fun refreshMeals(school: NeisSchoolRef, date: LocalDate, force: Boolean = false): MealSnapshot = mealLock.withLock {
        val cached = cachedMeals(school, date)
        if (!force && cached?.isFresh(date) == true) return@withLock cached
        val week = weekStart(date)
        val meals = mealClient().meals(school, week, week.plusDays(6))
        currentCoroutineContext().ensureActive()
        val snapshot = MealSnapshot(school, week.toString(), System.currentTimeMillis(), meals)
        database.meals().save(MealSnapshotEntity(school.officeCode, school.schoolCode, week.toString(), json.encodeToString(snapshot)))
        cacheEvents.tryEmit(Unit)
        snapshot
    }
    /**
     * 역할: 저장 후 3개월이 지난 시간표와 급식 캐시를 삭제하고 변경을 알린다.
     * 입력: 현재 시각의 epoch 밀리초 값이며 생략하면 시스템 현재 시각.
     * 출력: 삭제한 캐시 행 수.
     */
    suspend fun deleteExpiredCache(now: Long = System.currentTimeMillis()): Int {
        val deleted = database.deleteExpiredCache(now)
        if (deleted > 0) cacheEvents.tryEmit(Unit)
        return deleted
    }
    /**
     * 역할: 저장된 급식 자료를 비운다.
     * 입력: 없음.
     * 출력: 없음(Unit).
     */
    suspend fun clearMealCache() = mealLock.withLock { database.meals().clear(); cacheEvents.tryEmit(Unit); Unit }
    /**
     * 역할: 저장된 시간표 자료를 비운다.
     * 입력: 없음.
     * 출력: 없음(Unit).
     */
    suspend fun clearCache() {
        mealLock.withLock { database.withTransaction { database.snapshots().clear(); database.meals().clear() } }
        cacheEvents.tryEmit(Unit)
    }
}
