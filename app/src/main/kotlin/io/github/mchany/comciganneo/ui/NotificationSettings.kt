@file:OptIn(ExperimentalMaterial3Api::class)
package io.github.mchany.comciganneo.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mchany.comciganneo.AlarmEditor
import io.github.mchany.comciganneo.NeoApplication
import io.github.mchany.comciganneo.NeoState
import io.github.mchany.comciganneo.NeoViewModel
import io.github.mchany.comciganneo.model.*
import io.github.mchany.comciganneo.notifications.*
import java.util.UUID

@Composable
fun NotificationSettings(state: NeoState, viewModel: NeoViewModel) {
    val context = LocalContext.current
    val app = context.applicationContext as NeoApplication
    var accessVersion by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun refreshAccess() {
        accessVersion++
        app.refreshNotificationSchedules()
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refreshAccess() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refreshAccess() }
    val allowed = remember(accessVersion) { DailyNotificationPublisher.allowed(context) }
    val exact = remember(accessVersion) { DailyNotificationScheduler(context).canScheduleExactly() }
    val alarms = state.preferences.alarms
    var permissionFor by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(permissionFor, alarms, state.alarmError) {
        val id = permissionFor ?: return@LaunchedEffect
        if (state.alarmError != null) {
            permissionFor = null
        } else if (alarms.any { it.id == id && it.enabled }) {
            permissionFor = null
            if (Build.VERSION.SDK_INT >= 33 && !DailyNotificationPublisher.allowed(context)) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NotificationKind.entries.forEach { kind ->
            val items = remember(alarms, kind) {
                alarms.filter { it.kind == kind }.sortedWith(compareBy({ it.minutes }, { it.target }, { it.id }))
            }
            AlarmGroup(kind, items, !state.alarmSaving && !state.notificationSetupSaving,
                onAdd = { viewModel.editAlarm(DailyAlarm(UUID.randomUUID().toString(), kind), isNew = true) },
                onEdit = { viewModel.editAlarm(it, isNew = false) },
                onToggle = { alarm, enabled ->
                    if (enabled) permissionFor = alarm.id
                    viewModel.setAlarmEnabled(alarm.id, enabled)
                })
            if (items.any { it.enabled }) {
                if (kind == NotificationKind.MEALS && state.mealSchool == null) {
                    Text("급식 학교를 연결하면 알림을 받을 수 있어요.", style = MaterialTheme.typography.bodySmall)
                }
                val channelAllowed = remember(accessVersion, kind) { DailyNotificationPublisher.allowed(context, kind) }
                if (allowed && !channelAllowed) {
                    TextButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, DailyNotificationPublisher.channel(kind)))
                    }) { Text("${kind.label} 차단 해제") }
                }
            }
        }
        val anyEnabled = alarms.any { it.enabled }
        if (anyEnabled && !allowed) {
            Text("알림 권한이 꺼져 있어요. 시스템 설정에서 허용해 주세요.", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text("시스템 알림 설정") }
        }
        if (anyEnabled && !exact && Build.VERSION.SDK_INT >= 31) {
            Text("정확한 시각에 받으려면 알람 및 리마인더를 허용해 주세요. 허용하지 않으면 알림이 늦어질 수 있어요.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri()))
            }) { Text("정확한 시각 허용") }
        }
        Text("매일 한국 시간 기준", Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.alarmEditor == null) state.alarmError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    state.alarmEditor?.let { editor ->
        key(editor.alarm.id) {
            AlarmEditorSheet(editor, state.alarmSaving, state.alarmError,
                onDismiss = viewModel::closeAlarmEditor, onDelete = viewModel::deleteAlarm,
                onInputChanged = viewModel::clearAlarmEditorError,
                onSave = { minutes, target ->
                    if (editor.isNew) permissionFor = editor.alarm.id
                    viewModel.saveAlarm(minutes, target)
                })
        }
    }
}

@Composable
private fun AlarmGroup(
    kind: NotificationKind, alarms: List<DailyAlarm>, enabled: Boolean,
    onAdd: () -> Unit, onEdit: (DailyAlarm) -> Unit, onToggle: (DailyAlarm, Boolean) -> Unit,
) {
    var expanded by rememberSaveable(kind) { mutableStateOf(false) }
    OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Row(Modifier.fillMaxWidth().testTag("alarm-group-${kind.key}")
            .clickable(role = Role.Button, onClickLabel = if (expanded) "접기" else "펼치기") { expanded = !expanded }
            .semantics { stateDescription = if (expanded) "펼쳐짐" else "접힘" }
            .padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(kind.label, style = MaterialTheme.typography.titleMedium)
                Text("켜짐 ${alarms.count { it.enabled }}개", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null)
        }
        if (expanded) {
            Column(Modifier.padding(horizontal = 12.dp)) {
                alarms.forEach { alarm ->
                    val label = "${alarm.target.label} ${if (kind == NotificationKind.MEALS) "급식" else "시간표"}"
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).testTag("alarm-row-${alarm.id}")
                            .clickable(enabled = enabled, role = Role.Button, onClickLabel = "편집") { onEdit(alarm) }
                            .heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.Center) {
                            Text(alarm.timeLabel, style = MaterialTheme.typography.titleMedium)
                            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = alarm.enabled, enabled = enabled, onCheckedChange = { onToggle(alarm, it) },
                            modifier = Modifier.padding(end = 4.dp).testTag("alarm-switch-${alarm.id}")
                                .semantics { contentDescription = "${alarm.timeLabel} $label 알림" })
                    }
                    HorizontalDivider()
                }
                TextButton(enabled = enabled, onClick = onAdd, modifier = Modifier.testTag("alarm-add-${kind.key}")) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("${kind.label} 추가")
                }
            }
        }
    }
}

@Composable
private fun AlarmEditorSheet(
    editor: AlarmEditor, saving: Boolean, error: String?,
    onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Int, NotificationTarget) -> Unit,
    onInputChanged: () -> Unit,
) {
    val alarm = editor.alarm
    var hour by rememberSaveable { mutableStateOf((alarm.minutes / 60).toString().padStart(2, '0')) }
    var minute by rememberSaveable { mutableStateOf((alarm.minutes % 60).toString().padStart(2, '0')) }
    var target by rememberSaveable { mutableStateOf(alarm.target) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val validHour = hour.toIntOrNull()?.takeIf { it in 0..23 }
    val validMinute = minute.toIntOrNull()?.takeIf { it in 0..59 }
    val currentSaving by rememberUpdatedState(saving)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = {
        it != SheetValue.Hidden || !currentSaving
    })
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${alarm.kind.label} ${if (editor.isNew) "추가" else "편집"}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("알림 시각", style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AlarmTimeField("시", hour, validHour == null && hour.isNotEmpty(), saving, ImeAction.Next) {
                    hour = it
                    onInputChanged()
                }
                Text(":", style = MaterialTheme.typography.titleLarge)
                AlarmTimeField("분", minute, validMinute == null && minute.isNotEmpty(), saving, ImeAction.Done) {
                    minute = it
                    onInputChanged()
                }
            }
            if (validHour == null || validMinute == null) {
                Text("시는 0~23, 분은 0~59로 입력해 주세요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text("받을 내용", style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                NotificationTarget.entries.forEachIndexed { index, choice ->
                    SegmentedButton(selected = target == choice, onClick = {
                        if (target != choice) {
                            target = choice
                            onInputChanged()
                        }
                    }, enabled = !saving,
                        shape = SegmentedButtonDefaults.itemShape(index, NotificationTarget.entries.size),
                        modifier = Modifier.testTag("alarm-target-${choice.name}")) { Text(choice.label) }
                }
            }
            error?.let { Text(it, Modifier.testTag("alarm-error"), color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!editor.isNew) {
                    TextButton(onClick = { confirmDelete = true }, enabled = !saving,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("삭제") }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss, enabled = !saving) { Text("취소") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    if (validHour != null && validMinute != null) onSave(validHour * 60 + validMinute, target)
                }, enabled = !saving && validHour != null && validMinute != null) { Text("저장") }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("${alarm.timeLabel} 알림을 삭제할까요?") },
            confirmButton = { TextButton(modifier = Modifier.testTag("alarm-confirm-delete"), onClick = {
                confirmDelete = false
                onDelete()
            }) { Text("삭제", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } })
    }
}

@Composable
private fun AlarmTimeField(
    label: String, value: String, invalid: Boolean, saving: Boolean, action: ImeAction, onChange: (String) -> Unit,
) {
    OutlinedTextField(value, onValueChange = { if (it != value && it.length <= 2 && it.all { c -> c in '0'..'9' }) onChange(it) },
        modifier = Modifier.width(96.dp), label = { Text(label) }, singleLine = true, enabled = !saving, isError = invalid,
        textStyle = MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = action))
}

@Composable
fun InitialNotificationSetupScreen(state: NeoState, viewModel: NeoViewModel) {
    val canNavigate = !state.notificationSetupSaving && !state.alarmSaving
    BackHandler { if (canNavigate) viewModel.backToMealSetup() }
    Scaffold(topBar = {
        TopAppBar(title = { Text("초기 설정 · 3/3") }, navigationIcon = {
            IconButton(onClick = viewModel::backToMealSetup, enabled = canNavigate) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "급식 학교 다시 선택")
            }
        })
    }) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("하루를 미리 알려드릴게요", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("원하는 시각에 오늘이나 내일의 시간표와 급식을 받아 보세요. 설정 탭에서 언제든 바꿀 수 있어요.")
            NotificationSettings(state, viewModel)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = viewModel::finishNotificationSetup, enabled = canNavigate, modifier = Modifier.fillMaxWidth()) { Text("설정 완료") }
        }
    }
}
