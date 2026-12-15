package io.github.mchany.comciganneo.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.mchany.comciganneo.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import kotlin.test.*

class AlarmPreferencesTest {
    @get:Rule val files = TemporaryFolder()
    private val date = LocalDate.of(2026, 12, 3)
    private val morning = DailyAlarm("morning", NotificationKind.TIMETABLE, 450)
    private val evening = DailyAlarm("evening", NotificationKind.TIMETABLE, 1200, NotificationTarget.TOMORROW)

    @Test fun migratesExplicitSettingsAndOnlyMatchingReceipts() {
        val data = mutablePreferencesOf(
            booleanPreferencesKey("notification_timetable_enabled") to false,
            intPreferencesKey("notification_timetable_minutes") to 450,
            intPreferencesKey("notification_meals_minutes") to 660,
            stringSetPreferencesKey("notification_timetable_delivered_slots") to setOf("$date|450"),
            stringSetPreferencesKey("notification_meals_delivered_slots") to setOf("$date|690"),
            stringPreferencesKey("selection") to "unchanged",
        )
        AlarmPreferences.migrateLegacy(data, date)
        val (timetable, meals) = AlarmPreferences.read(data)
        assertEquals(morning.copy(id = "legacy-timetable", enabled = false), timetable)
        assertEquals(DailyAlarm("legacy-meals", NotificationKind.MEALS, 660, enabled = false), meals)
        assertTrue(AlarmPreferences.delivered(data, timetable.id, date))
        assertFalse(AlarmPreferences.delivered(data, meals.id, date))
        assertEquals("unchanged", data[stringPreferencesKey("selection")])
        assertNull(data[booleanPreferencesKey("notification_timetable_enabled")])
        AlarmPreferences.delete(data, timetable.id)
        AlarmPreferences.delete(data, meals.id)
        AlarmPreferences.migrateLegacy(data, date)
        assertEquals(emptyList(), AlarmPreferences.read(data))
        assertFalse(AlarmPreferences.delivered(data, timetable.id, date))
    }

    @Test fun freshInstallIsEmptyAndPartialLegacySettingsUseDefaults() {
        val fresh = mutablePreferencesOf()
        AlarmPreferences.migrateLegacy(fresh, date)
        assertEquals(emptyList(), AlarmPreferences.read(fresh))
        val legacy = mutablePreferencesOf(
            booleanPreferencesKey("notification_meals_enabled") to true,
            stringPreferencesKey("notification_meals_delivered") to date.toString(),
            stringPreferencesKey("notification_timetable_delivered") to date.toString(),
        )
        AlarmPreferences.migrateLegacy(legacy, date)
        assertEquals(listOf(DailyAlarm("legacy-meals", NotificationKind.MEALS)), AlarmPreferences.read(legacy))
        assertTrue(AlarmPreferences.delivered(legacy, "legacy-meals", date))
        assertFalse(AlarmPreferences.delivered(legacy, "legacy-timetable", date))
    }

    @Test fun validatesDuplicatesAndStaleEditsWithoutTouchingSiblings() {
        val data = mutablePreferencesOf()
        AlarmPreferences.save(data, morning, isNew = true)
        AlarmPreferences.save(data, evening, isNew = true)
        val sameTimeTomorrow = morning.copy(id = "tomorrow", target = NotificationTarget.TOMORROW)
        AlarmPreferences.save(data, sameTimeTomorrow, isNew = true)
        assertFailsWith<IllegalArgumentException> { AlarmPreferences.save(data, morning.copy(id = "duplicate", enabled = false), true) }
        assertFailsWith<IllegalArgumentException> { AlarmPreferences.save(data, morning.copy(minutes = 1), true) }
        assertFailsWith<IllegalArgumentException> { AlarmPreferences.save(data, evening.copy(minutes = 450), false) }
        AlarmPreferences.markDelivered(data, morning.id, date)
        assertFalse(AlarmPreferences.delivered(data, sameTimeTomorrow.id, date))
        AlarmPreferences.save(data, morning.copy(minutes = 500), false)
        assertTrue(AlarmPreferences.delivered(data, morning.id, date))
        assertFalse(AlarmPreferences.delivered(data, morning.id, date.plusDays(1)))
        AlarmPreferences.setEnabled(data, evening.id, false)
        AlarmPreferences.delete(data, morning.id)
        assertFailsWith<IllegalArgumentException> { AlarmPreferences.save(data, morning, false) }
        AlarmPreferences.markDelivered(data, morning.id, date)
        assertFalse(AlarmPreferences.delivered(data, morning.id, date))
        assertEquals(listOf(evening.copy(enabled = false), sameTimeTomorrow), AlarmPreferences.read(data))
    }

    @Test fun datastoreMigratesBeforeConcurrentWritesAndPersistsDeletionsAcrossRestart() = runBlocking {
        val file = files.root.resolve("settings.preferences_pb")
        suspend fun withStore(migrate: Boolean, action: suspend (DataStore<Preferences>) -> Unit) {
            val job = SupervisorJob()
            try {
                val store = PreferenceDataStoreFactory.create(
                    migrations = if (migrate) listOf(AlarmPreferences) else emptyList(),
                    scope = CoroutineScope(Dispatchers.IO + job),
                    produceFile = { file },
                )
                action(store)
            } finally {
                job.cancelAndJoin()
            }
        }

        withStore(migrate = false) { store ->
            store.edit { it[booleanPreferencesKey("notification_meals_enabled")] = true }
        }
        withStore(migrate = true) { store ->
            coroutineScope {
                for (alarm in listOf(morning, evening)) launch {
                    store.edit { AlarmPreferences.save(it, alarm, isNew = true) }
                }
            }
            val alarms = AlarmPreferences.read(store.data.first())
            assertEquals(setOf("legacy-meals", morning.id, evening.id), alarms.map { it.id }.toSet())
            for (alarm in alarms) store.edit { AlarmPreferences.delete(it, alarm.id) }
        }
        withStore(migrate = true) { store ->
            assertEquals(emptyList(), AlarmPreferences.read(store.data.first()))
        }
    }
}
