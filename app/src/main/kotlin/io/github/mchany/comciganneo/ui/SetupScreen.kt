@file:OptIn(ExperimentalMaterial3Api::class)
package io.github.mchany.comciganneo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.mchany.comciganneo.NeoState
import io.github.mchany.comciganneo.NeoViewModel
import io.github.mchany.comciganneo.model.School

@Composable
/**
 * 역할: 학교와 학급을 선택하는 설정 화면을 표시한다.
 * 입력: state: NeoState, viewModel: NeoViewModel.
 * 출력: 없음(Unit).
 */
internal fun SetupScreen(state: NeoState, viewModel: NeoViewModel) {
    SetupScreen(state, viewModel::search, viewModel::candidate, viewModel::select, viewModel::closeSetup)
}

@Composable
internal fun SetupScreen(
    state: NeoState,
    onSearch: (String) -> Unit,
    onCandidate: (School) -> Unit,
    onSelect: (Int, Int) -> Unit,
    onClose: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var hasSubmittedSearch by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    var grade by remember(state.candidate) { mutableIntStateOf(1) }
    var classNumber by remember(state.candidate, grade) { mutableIntStateOf(1) }
    val canClose = state.preferences.selection != null
    val validQuery = query.trim().length >= 2

    fun submitSearch() {
        if (state.searching) return
        if (validQuery) {
            hasSubmittedSearch = true
            listState.requestScrollToItem(0)
        }
        onSearch(query)
    }

    BackHandler(canClose, onBack = onClose)
    Scaffold(topBar = {
        TopAppBar(title = { Text(if (state.preferences.selection == null || state.preferences.initialSetupPending) "초기 설정 · 1/3" else "컴시간neo") }, navigationIcon = {
            if (canClose) IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "돌아가기") }
        })
    }) { padding ->
        LazyColumn(
            Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()
                .testTag(if (state.searching) "school-setup-loading" else "school-setup-ready"),
            state = listState,
            contentPadding = PaddingValues(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (!hasSubmittedSearch) {
                item(key = "intro-icon") {
                    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Icon(Icons.Rounded.CalendarMonth, null, Modifier.padding(20.dp).size(36.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                item(key = "intro-copy") {
                    Text("우리 반의 하루,\n한눈에.", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Text("학교와 학급을 선택하면\n오늘 수업과 바뀐 시간표를 알려드려요.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = "search-form") {
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("학교 이름") },
                    placeholder = { Text("예: 중일고등학교") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp), leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitSearch() }))
                Spacer(Modifier.height(12.dp))
                Button(onClick = ::submitSearch, enabled = validQuery && !state.searching,
                    modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("학교 검색") }
            }
            if (state.searching) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.setupError?.let { error ->
                item { Box(Modifier.testTag("school-setup-error")) { MessageCard(error) } }
            }
            if (state.candidate != null && state.classCounts.isNotEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(24.dp)) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(state.candidate.name, style = MaterialTheme.typography.titleLarge)
                            Text(state.candidate.region, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                NumberPicker("학년", grade, state.classCounts.indices.map { it + 1 }.filter { state.classCounts[it - 1] > 0 }, Modifier.weight(1f)) { grade = it }
                                NumberPicker("반", classNumber, (1..(state.classCounts.getOrNull(grade - 1) ?: 0)).toList(), Modifier.weight(1f)) { classNumber = it }
                            }
                            Button(
                                onClick = { onSelect(grade, classNumber) },
                                modifier = Modifier.fillMaxWidth().testTag("school-setup-start-class"),
                            ) { Text("이 학급으로 시작") }
                        }
                    }
                }
            } else if (hasSubmittedSearch) {
                if (state.searched && state.searchResults.isEmpty() && !state.searching && state.setupError == null) item {
                    Text(
                        "검색된 학교가 없어요. 학교 이름을 줄여서 검색해 보세요.",
                        modifier = Modifier.testTag("school-setup-error"),
                    )
                }
                items(state.searchResults, key = { it.code }) { school ->
                    OutlinedCard(
                        onClick = {
                            focusManager.clearFocus()
                            listState.requestScrollToItem(0)
                            onCandidate(school)
                        },
                        modifier = Modifier.fillMaxWidth().testTag("school-setup-result"),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        ListItem(headlineContent = { Text(school.name) }, supportingContent = { Text(school.region) },
                            trailingContent = { Icon(Icons.Rounded.ChevronRight, null) })
                    }
                }
            }
            item { Text("컴시간을 사용하는 학교만 검색할 수 있어요.\n공식 서비스와 독립된 오픈소스 클라이언트입니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
/**
 * 역할: 숫자 선택 UI를 표시하고 선택 결과를 전달한다.
 * 입력: label: String, selected: Int, values: List<Int>, modifier: Modifier, onSelect: (Int) -> Unit.
 * 출력: 없음(Unit).
 */
private fun NumberPicker(label: String, selected: Int, values: List<Int>, modifier: Modifier, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text("$selected$label"); Icon(Icons.Rounded.ExpandMore, null) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            values.forEach { value -> DropdownMenuItem(text = { Text("$value$label") }, onClick = { onSelect(value); expanded = false }) }
        }
    }
}
