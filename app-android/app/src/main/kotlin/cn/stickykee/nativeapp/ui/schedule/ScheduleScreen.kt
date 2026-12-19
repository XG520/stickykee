package cn.stickykee.nativeapp.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.CalendarApi
import cn.stickykee.nativeapp.common.api.CalendarEventInput
import cn.stickykee.nativeapp.common.api.PrefsApi
import cn.stickykee.nativeapp.common.model.ScheduleItem
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.ui.components.GlassConfirm
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkDateField
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkSegmented
import cn.stickykee.nativeapp.ui.design.SkStat
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkTopBar
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalDate
import java.util.UUID

private data class ScheduleGroup(val date: String, val items: List<ScheduleItem>)

private val scheduleKindOptions = listOf("工作", "休假", "纪念日", "生日", "节日", "其他")
private val scheduleKindValues = listOf("work", "off", "anniversary", "birthday", "festival", "other")
private val scheduleRepeatOptions = listOf("一次", "每年")
private const val repeatOnceIndex = 0
private const val repeatYearlyIndex = 1

/**
 * 原生日程页：读写账号级 `schedules` 偏好，与后端 holiday 传感器联动。
 * 坏数据在模型层跳过；单条校验失败不覆盖整份偏好。
 */
@Composable
fun ScheduleScreen(
    prefsApi: PrefsApi,
    calendarApi: CalendarApi? = null,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()

    var localItems by remember { mutableStateOf<List<ScheduleItem>>(emptyList()) }
    var haItems by remember { mutableStateOf<List<ScheduleItem>>(emptyList()) }
    var haError by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var showSubscribedCalendars by remember { mutableStateOf(false) }

    val hasSubscribedEvents = remember(haItems) { haItems.any { it.isInformationalCalendar } }
    val scheduleHaItems = remember(haItems) { haItems.filterNot { it.isInformationalCalendar } }
    val almanacItems = remember(haItems) {
        haItems.filter { it.isInformationalCalendar || it.category == "birthday" }
    }
    val items = remember(localItems, scheduleHaItems) { localItems + scheduleHaItems }

    var showForm by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ScheduleItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ScheduleItem?>(null) }

    var formDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var formStart by remember { mutableStateOf("") }
    var formEnd by remember { mutableStateOf("") }
    var formTitle by remember { mutableStateOf("") }
    var formNote by remember { mutableStateOf("") }
    var formKindIndex by remember { mutableStateOf(scheduleKindValues.indexOf("other")) }
    var formRepeatIndex by remember { mutableStateOf(repeatOnceIndex) }
    var formError by remember { mutableStateOf("") }

    fun refresh() {
        scope.launch {
            loading = true
            error = ""
            haError = ""
            val localResult = runCatching { prefsApi.all() }
                .mapCatching { prefs ->
                    val raw = when (val element = prefs[PrefsApi.Keys.SCHEDULES]) {
                        is JsonPrimitive -> element.contentOrNull
                        is JsonArray -> element.toString()
                        else -> null
                    }
                    ScheduleItem.parse(raw)
                }
            val local = localResult.getOrDefault(emptyList())
            localResult.onSuccess { localItems = it }.onFailure { error = it.message ?: "日程加载失败" }

            val haResult = runCatching {
                val today = LocalDate.now()
                val start = today.minusDays(7).toString()
                val end = today.plusDays(60).toString()
                calendarApi?.events(start = start, end = end).orEmpty()
            }.mapCatching { events ->
                events
                    .filterNot { ev ->
                        local.any { localItem ->
                            ScheduleItem.belongsToLocal(
                                local = localItem,
                                eventId = ev.id,
                                calendarId = ev.calendarId,
                                localRef = ev.localRef,
                            )
                        }
                    }
                    .mapNotNull { ev ->
                        if (!ScheduleItem.isValidDate(ev.startDate) || ev.title.isBlank()) return@mapNotNull null
                        ScheduleItem.fromHaEvent(
                            eventId = ev.id.ifBlank { ev.calendarId + "|" + ev.title + "|" + ev.start },
                            calendarId = ev.calendarId,
                            calendar = ev.calendar,
                            title = ev.title,
                            description = ev.description,
                            location = ev.location,
                            startDate = ev.startDate,
                            startTime = ev.startTime,
                            endDate = ev.endDate.ifBlank { ev.startDate },
                            endTime = ev.endTime,
                            allDay = ev.allDay,
                            category = ev.category,
                            haDeletable = ev.canDelete,
                        )
                    }
            }
            haResult.onSuccess { haItems = it }.onFailure { haError = it.message ?: "HA日历加载失败" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    fun openForm(item: ScheduleItem?) {
        editing = item
        formDate = item?.date ?: LocalDate.now().toString()
        formStart = item?.start.orEmpty()
        formEnd = item?.end.orEmpty()
        formTitle = item?.title.orEmpty()
        formNote = item?.note.orEmpty()
        formKindIndex = scheduleKindValues.indexOf(item?.canonicalKind ?: "other")
            .takeIf { it >= 0 } ?: scheduleKindValues.indexOf("other")
        formRepeatIndex = if (item?.canonicalRepeat == "yearly") repeatYearlyIndex else repeatOnceIndex
        formError = ""
        showForm = true
    }

    fun save() {
        val title = formTitle.trim()
        val date = formDate.trim()
        val start = formStart.trim()
        val end = formEnd.trim()
        val note = formNote.trim()
        if (!ScheduleItem.isValidDate(date)) {
            formError = "请选择有效日期"
            return
        }
        if (title.isEmpty()) {
            formError = "请填写日程标题"
            return
        }
        if (!ScheduleItem.isValidTime(start) || !ScheduleItem.isValidTime(end)) {
            formError = "时间需为 HH:mm，可留空"
            return
        }
        if (start.isBlank() && end.isNotBlank()) {
            formError = "请同时填写开始时间"
            return
        }
        val kind = scheduleKindValues.getOrElse(formKindIndex) { "other" }
        val repeat = if (formRepeatIndex == repeatYearlyIndex) "yearly" else "once"
        val target = editing
        saving = true
        formError = ""
        scope.launch {
            var saved: List<ScheduleItem>? = null
            var savedItem: ScheduleItem? = null
            val localSaved = runCatching {
                val id = target?.id?.ifBlank { UUID.randomUUID().toString().replace("-", "") }
                    ?: UUID.randomUUID().toString().replace("-", "")
                val old = target?.let { editingTarget ->
                    localItems.firstOrNull { it.id == editingTarget.id } ?: editingTarget
                }
                val next = if (target == null || old == null) {
                    val created = ScheduleItem(
                        id = id,
                        date = date,
                        start = start,
                        end = end,
                        title = title,
                        note = note,
                        kind = kind,
                        repeat = repeat,
                    )
                    savedItem = created
                    localItems + created
                } else {
                    val updated = old.copy(
                        id = id,
                        date = date,
                        start = start,
                        end = end,
                        title = title,
                        note = note,
                        kind = kind,
                        repeat = repeat,
                    )
                    savedItem = updated
                    localItems.map { if (it.id == old.id) updated else it }
                }
                val json = stickyJson.encodeToString(ListSerializer(ScheduleItem.serializer()), next)
                prefsApi.putJson(PrefsApi.Keys.SCHEDULES to JsonPrimitive(json))
                localItems = next
                saved = next
            }
            localSaved.onFailure {
                formError = it.message ?: "保存失败"
                saving = false
                return@launch
            }

            showForm = false
            editing = null
            val itemToSync = savedItem
            val oldToSync = target?.let { editingTarget ->
                localItems.firstOrNull { current -> current.id == editingTarget.id }
            }
            if (calendarApi != null && itemToSync != null) {
                runCatching {
                    // 已同步事件先删旧值再创建，避免 HA 不支持 update 动作时产生无法追踪的重复事件。
                    if (oldToSync != null && oldToSync.calendarId.isNotBlank()) {
                        calendarApi.deleteEvent(
                            calendarId = oldToSync.calendarId,
                            eventId = oldToSync.externalId.takeUnless { it.startsWith("stickykee:") }.orEmpty(),
                            localRef = oldToSync.id,
                            date = oldToSync.date,
                        )
                    }
                    val created = calendarApi.createEvent(
                        CalendarEventInput(
                            clientRef = itemToSync.id,
                            title = itemToSync.title,
                            description = itemToSync.note,
                            startDate = itemToSync.date,
                            startTime = itemToSync.start,
                            endDate = itemToSync.date,
                            endTime = itemToSync.end,
                            allDay = itemToSync.start.isBlank(),
                        )
                    )
                    val mapped = itemToSync.copy(
                        calendarId = created.calendarId.ifBlank { itemToSync.calendarId },
                        calendar = created.calendar.ifBlank { itemToSync.calendar },
                        externalId = created.id.ifBlank { "stickykee:${itemToSync.id}" },
                    )
                    val next = saved.orEmpty().map { if (it.id == mapped.id) mapped else it }
                    val json = stickyJson.encodeToString(ListSerializer(ScheduleItem.serializer()), next)
                    prefsApi.putJson(PrefsApi.Keys.SCHEDULES to JsonPrimitive(json))
                    localItems = next
                }.onFailure {
                    haError = "本地日程已保存，但同步到 HA 失败：${it.message ?: "未知错误"}"
                }
            }
            saving = false
        }
    }

    fun remove(item: ScheduleItem) {
        scope.launch {
            saving = true
            if (item.isHaEvent) {
                if (calendarApi == null || !item.canDeleteFromHa) {
                    error = "该日历为只读订阅源，不能直接删除；可在 HA 中取消对应日历订阅。"
                    saving = false
                    return@launch
                }
                val deleteResult = runCatching {
                    calendarApi.deleteEvent(
                        calendarId = item.calendarId,
                        eventId = item.externalId,
                        date = item.date,
                    )
                }
                deleteResult.onSuccess {
                    haItems = haItems.filterNot { it.id == item.id }
                }.onFailure {
                    error = "HA 事件删除失败：${it.message ?: "未知错误"}"
                }
                saving = false
                return@launch
            }

            if (calendarApi != null && item.calendarId.isNotBlank()) {
                val deleteResult = runCatching {
                    calendarApi.deleteEvent(
                        calendarId = item.calendarId,
                        eventId = item.externalId.takeUnless { it.startsWith("stickykee:") }.orEmpty(),
                        localRef = item.id,
                        date = item.date,
                    )
                }
                deleteResult.onFailure {
                    error = "HA 日程删除失败，本地日程已保留：${it.message ?: "未知错误"}"
                    saving = false
                    return@launch
                }
            }
            runCatching {
                val next = localItems.filter { it.id != item.id }
                val json = stickyJson.encodeToString(ListSerializer(ScheduleItem.serializer()), next)
                prefsApi.putJson(PrefsApi.Keys.SCHEDULES to JsonPrimitive(json))
                localItems = next
            }.onFailure { error = it.message ?: "删除失败" }
            saving = false
        }
    }

    val today = LocalDate.now().toString()
    val todayCount = items.count { it.matchesDay(today) }
    val upcomingCount = items.count { it.isUpcoming(today) }
    val pastCount = items.size - upcomingCount

    val groups = remember(items, today) {
        val upcoming = items.filter { it.isUpcoming(today) }
            .sortedWith(compareBy({ it.date }, { it.start }, { it.title }))
        val past = items.filter { !it.isUpcoming(today) }
            .sortedWith(compareByDescending<ScheduleItem> { it.date }.thenBy { it.start }.thenBy { it.title })
        (upcoming + past).groupBy { it.date }.map { (date, group) ->
            ScheduleGroup(date, group.sortedWith(compareBy({ it.start }, { it.title })))
        }
    }

    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = Sk.pageH, vertical = Sk.gap),
            verticalArrangement = Arrangement.spacedBy(Sk.gap),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                    SkStat(
                        modifier = Modifier.weight(1f),
                        label = "今日",
                        value = todayCount.toString(),
                        unit = "项",
                        sub = "今天安排",
                        icon = Icons.Outlined.CalendarMonth,
                    )
                    SkStat(
                        modifier = Modifier.weight(1f),
                        label = "未来",
                        value = upcomingCount.toString(),
                        unit = "项",
                        sub = "含今日",
                        icon = Icons.Outlined.Event,
                    )
                    SkStat(
                        modifier = Modifier.weight(1f),
                        label = "过往",
                        value = pastCount.toString(),
                        unit = "项",
                        sub = "历史日程",
                        icon = Icons.Outlined.Delete,
                    )
                }
            }

            if (hasSubscribedEvents) {
                item {
                    SkSegmented(
                        options = listOf("日程安排", "节假日/黄历"),
                        selectedIndex = if (showSubscribedCalendars) 1 else 0,
                        onSelect = { showSubscribedCalendars = it == 1 },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (error.isNotEmpty()) {
                item { Text(error, style = SkType.label, color = p.err) }
            }
            if (haError.isNotEmpty()) {
                item { Text("HA日历：$haError", style = SkType.label, color = p.textMid) }
            }

            if (showSubscribedCalendars && hasSubscribedEvents) {
                item {
                    ScheduleAlmanacPanel(
                        events = almanacItems,
                        onDeleteEvent = { deleteTarget = it },
                    )
                }
            } else {
                when {
                    loading -> item {
                        SkEmpty(title = "正在读取日程", hint = "稍等，正在同步偏好", icon = Icons.Outlined.CalendarMonth)
                    }
                    groups.isEmpty() -> item {
                        SkEmpty(
                            title = "暂无日程",
                            hint = if (hasSubscribedEvents) {
                                "节假日和黄历已切换到日历视图，可点击上方“节假日/黄历”查看"
                            } else {
                                "添加后，当天日程会覆盖节假日传感器；无日程时按法定节假日规则显示"
                            },
                            icon = Icons.Outlined.Event,
                        )
                    }
                    else -> items(groups, key = { it.date }) { group ->
                        Text(
                            text = group.date,
                            style = SkType.sub.copy(fontWeight = FontWeight.SemiBold),
                            color = p.textHi,
                            modifier = Modifier.padding(top = t.space1),
                        )
                        Spacer(Modifier.height(t.space1))
                        group.items.forEach { item ->
                            ScheduleRow(
                                item = item,
                                onEdit = if (item.isHaEvent) ({}) else ({ openForm(item) }),
                                onDelete = if (!item.isHaEvent || item.canDeleteFromHa) {
                                    { deleteTarget = item }
                                } else {
                                    {}
                                },
                            )
                            Spacer(Modifier.height(t.space1))
                        }
                    }
                }
            }
        }
    }

    SkTopBar(
        title = "日程",
        onBack = onBack,
        actions = {
            SkIconButton(
                icon = Icons.Rounded.Add,
                contentDescription = "新增日程",
                onClick = { openForm(null) },
                filled = true,
            )
        },
    )

    if (showForm) {
        GlassSheet(
            title = if (editing == null) "新增日程" else "编辑日程",
            onDismissRequest = { if (!saving) showForm = false },
            scrollableContent = true,
        ) {
            GlassField(
                value = formTitle,
                onValueChange = { formTitle = it },
                placeholder = "日程标题（必填）",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space2))
            SkDateField(
                value = formDate,
                onValueChange = { formDate = it },
                label = "日期",
            )
            Spacer(Modifier.height(t.space2))
            Row(horizontalArrangement = Arrangement.spacedBy(t.space2)) {
                GlassField(
                    modifier = Modifier.weight(1f),
                    value = formStart,
                    onValueChange = { formStart = it },
                    placeholder = "开始 HH:mm",
                    keyboardType = KeyboardType.Text,
                )
                GlassField(
                    modifier = Modifier.weight(1f),
                    value = formEnd,
                    onValueChange = { formEnd = it },
                    placeholder = "结束 HH:mm",
                    keyboardType = KeyboardType.Text,
                )
            }
            Spacer(Modifier.height(t.space2))
            SkSegmented(
                options = scheduleKindOptions,
                selectedIndex = formKindIndex,
                onSelect = { formKindIndex = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space2))
            SkSegmented(
                options = scheduleRepeatOptions,
                selectedIndex = formRepeatIndex,
                onSelect = { formRepeatIndex = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space2))
            GlassField(
                value = formNote,
                onValueChange = { formNote = it },
                placeholder = "备注（可选）",
                modifier = Modifier.fillMaxWidth(),
            )
            if (formError.isNotEmpty()) {
                Spacer(Modifier.height(t.space2))
                Text(formError, style = SkType.label, color = p.err)
            }
            Spacer(Modifier.height(t.space3))
            PrimaryButton(
                text = if (editing == null) "保存日程" else "保存修改",
                onClick = ::save,
                enabled = !saving,
                loading = saving,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    deleteTarget?.let { target ->
        GlassConfirm(
            title = "删除日程",
            text = if (target.isHaEvent) {
                "确定从 HA 日历删除「${target.title}」吗？"
            } else {
                "确定删除「${target.title}」吗？若已同步，也会删除 HA 中对应事件。"
            },
            confirmText = "删除",
            dismissText = "取消",
            onConfirm = { remove(target); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }
}

@Composable
private fun ScheduleRow(
    item: ScheduleItem,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    SkSurface(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = SkType.body.copy(fontWeight = FontWeight.Medium),
                    color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = buildList {
                    if (item.timeText.isNotBlank()) add(item.timeText)
                    add(item.sourceText)
                    if (!item.isHaEvent) add(item.kindText)
                    if (item.canonicalRepeat == "yearly") add(item.repeatText)
                    if (item.note.isNotBlank()) add(item.note)
                }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = SkType.label,
                        color = p.textMid,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!item.isHaEvent) {
                SkIconButton(icon = Icons.Outlined.Edit, contentDescription = "编辑", onClick = onEdit, tint = p.textMid)
            }
            if (!item.isHaEvent || item.canDeleteFromHa) {
                SkIconButton(icon = Icons.Outlined.Delete, contentDescription = "删除", onClick = onDelete, tint = p.err)
            }
        }
    }
}
