package io.github.mchany.comciganneo.data

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.*
import io.github.mchany.comciganneo.model.DailyAlarm
import io.github.mchany.comciganneo.model.NotificationKind
import io.github.mchany.comciganneo.model.schoolToday
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

internal object AlarmPreferences : DataMigration<Preferences> {
    private val alarmsKey = stringPreferencesKey("daily_alarms")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun receiptKey(id: String) = stringPreferencesKey("daily_alarm_last_delivery_$id")

    override suspend fun shouldMigrate(currentData: Preferences): Boolean = alarmsKey !in currentData

    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().also { migrateLegacy(it, schoolToday()) }.toPreferences()

    override suspend fun cleanUp() = Unit

    fun migrateLegacy(data: MutablePreferences, date: LocalDate) {
        // An empty list is an intentional setting after the user deletes the last alarm.
        if (alarmsKey in data) return
        val alarms = mutableListOf<DailyAlarm>()
        for (kind in NotificationKind.entries) {
            val prefix = "notification_${kind.key}_"
            val enabledKey = booleanPreferencesKey(prefix + "enabled")
            val minutesKey = intPreferencesKey(prefix + "minutes")
            val slotsKey = stringSetPreferencesKey(prefix + "delivered_slots")
            val dateKey = stringPreferencesKey(prefix + "delivered")
            if (enabledKey in data || minutesKey in data) {
                val alarm = DailyAlarm(
                    id = "legacy-${kind.key}",
                    kind = kind,
                    minutes = (data[minutesKey] ?: kind.defaultMinutes).coerceIn(0, 1439),
                    enabled = data[enabledKey] ?: false,
                )
                alarms.add(alarm)
                if ("$date|${alarm.minutes}" in data[slotsKey].orEmpty() || data[dateKey] == date.toString()) {
                    data[receiptKey(alarm.id)] = date.toString()
                }
            }
            data.remove(enabledKey)
            data.remove(minutesKey)
            data.remove(slotsKey)
            data.remove(dateKey)
        }
        data[alarmsKey] = json.encodeToString(alarms.toList())
    }

    fun read(data: Preferences): List<DailyAlarm> =
        data[alarmsKey]?.let { json.decodeFromString<List<DailyAlarm>>(it) }.orEmpty()

    fun save(data: MutablePreferences, alarm: DailyAlarm, isNew: Boolean) {
        val alarms = read(data).toMutableList()
        val index = alarms.indexOfFirst { it.id == alarm.id }
        if (isNew) {
            require(index < 0) { "이미 저장된 알림이에요." }
        } else {
            require(index >= 0) { "삭제된 알림이에요." }
        }
        require(alarms.none { it.id != alarm.id && it.kind == alarm.kind && it.minutes == alarm.minutes && it.target == alarm.target }) {
            "같은 종류와 대상 날짜에 같은 시각의 알림이 있어요."
        }
        if (isNew) alarms.add(alarm) else alarms[index] = alarm
        data[alarmsKey] = json.encodeToString(alarms.toList())
    }

    fun delete(data: MutablePreferences, id: String) {
        data[alarmsKey] = json.encodeToString(read(data).filterNot { it.id == id })
        data.remove(receiptKey(id))
    }

    fun setEnabled(data: MutablePreferences, id: String, enabled: Boolean) {
        val alarms = read(data).map { if (it.id == id) it.copy(enabled = enabled) else it }
        data[alarmsKey] = json.encodeToString(alarms)
    }

    fun delivered(data: Preferences, id: String, date: LocalDate): Boolean =
        data[receiptKey(id)] == date.toString()

    fun markDelivered(data: MutablePreferences, id: String, date: LocalDate) {
        if (read(data).any { it.id == id }) data[receiptKey(id)] = date.toString()
    }
}
