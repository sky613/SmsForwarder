package kr.personal.cardrelay

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private var refresh by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        refresh++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = RelayStore(this)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) relayDark else relayLight) {
                SettingsScreen(this, store, refresh) { refresh++ }
            }
        }
    }
}

// 아이콘의 청록을 정체성으로 쓰고, 색은 상태(경로 정상·대기·끊김)에만 쓴다.
private val relayLight = lightColorScheme(
    primary = Color(0xFF006B5E), onPrimary = Color.White,
    primaryContainer = Color(0xFFADF3DB), onPrimaryContainer = Color(0xFF00201B),
    background = Color(0xFFF3F6F5), surface = Color(0xFFF3F6F5), onBackground = Color(0xFF1B2422),
    onSurface = Color(0xFF1B2422), onSurfaceVariant = Color(0xFF3F4947),
    surfaceContainer = Color(0xFFE7ECEA), surfaceContainerHigh = Color(0xFFE1E7E5),
    outline = Color(0xFF8A9693), outlineVariant = Color(0xFFBFC9C6), error = Color(0xFFB3261E),
)
private val relayDark = darkColorScheme(
    primary = Color(0xFF86D7C7), onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF0F4A41), onPrimaryContainer = Color(0xFFADF3DB),
    background = Color(0xFF101615), surface = Color(0xFF101615), onBackground = Color(0xFFDDE4E2),
    onSurface = Color(0xFFDDE4E2), onSurfaceVariant = Color(0xFFBFC9C6),
    surfaceContainer = Color(0xFF1A2120), surfaceContainerHigh = Color(0xFF242B2A),
    outline = Color(0xFF899390), outlineVariant = Color(0xFF3F4947), error = Color(0xFFFFB4AB),
)

@Composable
private fun waiting() = if (isSystemInDarkTheme()) Color(0xFFF2BE6B) else Color(0xFF9A6400)
private val digits = TextStyle(fontFeatureSettings = "tnum")

private enum class Action { Save, Enable, Test }
private const val INITIAL_PERMISSION_PROMPT = "initial_permission_prompt"

@Composable
private fun SettingsScreen(activity: MainActivity, store: RelayStore, refresh: Int, reload: () -> Unit) {
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(store) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        store.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { store.prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val saved = remember(revision) { store.config() }
    var recipient by rememberSaveable(saved.recipient) { mutableStateOf(saved.recipient) }
    var sender by rememberSaveable(saved.sender) { mutableStateOf(saved.sender) }
    var secondSender by rememberSaveable(saved.secondSender) { mutableStateOf(saved.secondSender) }
    var cardApp by rememberSaveable(saved.cardApp) { mutableStateOf(saved.cardApp) }
    var approvals by rememberSaveable(saved.approvals) { mutableStateOf(saved.approvals) }
    var cancellations by rememberSaveable(saved.cancellations) { mutableStateOf(saved.cancellations) }
    var sim by rememberSaveable(saved.sim) { mutableIntStateOf(saved.sim) }
    var action by remember { mutableStateOf<Action?>(null) }
    var picking by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val say = { message: String -> scope.launch { snackbar.showSnackbar(message) }; Unit }
    val permissions = remember(refresh) { relayPermissions.map { activity.granted(it) } }
    val missingPermissions = relayPermissions.filterIndexed { index, _ -> !permissions[index] }
    val sims = remember(refresh) { activity.activeSims() }
    val notificationAccess = remember(refresh) {
        Settings.Secure.getString(activity.contentResolver, "enabled_notification_listeners").orEmpty()
            .split(":").any { it.substringBefore("/") == activity.packageName }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { reload() }
    LaunchedEffect(refresh) {
        if (refresh == 0 || store.prefs.getBoolean(INITIAL_PERMISSION_PROMPT, false)) return@LaunchedEffect
        store.prefs.edit().putBoolean(INITIAL_PERMISSION_PROMPT, true).apply()
        if (missingPermissions.isNotEmpty()) launcher.launch(missingPermissions.toTypedArray())
    }
    val draft = Config(
        recipient = phone(recipient).orEmpty(),
        sender = phone(sender).orEmpty(),
        approvals = approvals,
        cancellations = cancellations,
        sim = sim,
        secondSender = phone(secondSender) ?: secondSender.trim(),
        cardApp = cardApp.trim(),
    )
    val dirty = draft != saved.copy(enabled = false)
    val editable = !saved.enabled
    val ready = draft.valid() && sims.any { it.id == sim }
    val simName = sims.find { it.id == sim }?.label ?: "선택한 SIM을 사용할 수 없음"
    val canEnable = ready && !dirty && permissions.all { it }
    val kinds = listOfNotNull("승인".takeIf { approvals }, "취소".takeIf { cancellations }).joinToString(" · ")

    // 경로는 편집 중인 값이 아니라 실제로 저장되어 동작하는 설정을 보여 준다.
    val savedSim = sims.find { it.id == saved.sim }
    val stops = buildList {
        add(Stop("카드사 문자", listOf(saved.sender, saved.secondSender).filter { it.isNotEmpty() }
            .joinToString("\n").ifEmpty { "등록한 번호 없음" },
            "문자 수신 권한이 꺼져 있습니다".takeIf { !permissions[0] }))
        if (saved.cardApp.isNotEmpty()) add(Stop("카드사 앱", activity.appLabel(saved.cardApp),
            "알림 접근이 꺼져 있습니다".takeIf { !notificationAccess }) {
            TextButton(onClick = { activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                contentPadding = PaddingValues(0.dp)) { Text("알림 접근 허용하기") }
        })
        add(Stop("이 휴대폰에서 발송", savedSim?.label ?: if (saved.sim < 0) "SIM을 고르지 않음" else "선택한 SIM 없음",
            when {
                !permissions[1] || !permissions[2] -> "문자 발송 권한이 꺼져 있습니다"
                saved.sim >= 0 && savedSim == null -> "선택한 SIM을 찾을 수 없습니다"
                else -> null
            }))
        add(Stop("받는 번호", saved.recipient.ifEmpty { "등록한 번호 없음" }))
    }
    val healthy = canEnable && stops.none { it.problem != null }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, bottomBar = {
        if (missingPermissions.isNotEmpty()) {
            PermissionBar(
                request = { launcher.launch(missingPermissions.toTypedArray()) },
                openSettings = {
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", activity.packageName, null)))
                },
            )
        }
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("카드 알림 전달", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val live = saved.enabled
            val container by animateColorAsState(
                if (live) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                tween(360), label = "hero")
            Surface(color = container, shape = RoundedCornerShape(28.dp)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    val switchable = saved.enabled || canEnable
                    Row(Modifier.fillMaxWidth().toggleable(saved.enabled, enabled = switchable, role = Role.Switch) { on ->
                        if (on) action = Action.Enable
                        else say(if (store.stop()) "자동 전달을 껐습니다." else "끄기 설정을 저장하지 못했습니다. 다시 시도해 주세요.")
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(when {
                                live && healthy -> "전달 중"
                                live -> "확인이 필요합니다"
                                else -> "꺼져 있습니다"
                            }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                            Text(when {
                                live && healthy -> "아래 경로로 결제 알림을 보냅니다."
                                live -> "빨간 구간을 고치기 전에는 전달되지 않을 수 있습니다."
                                canEnable -> "켜면 아래 경로로 결제 알림을 보냅니다."
                                dirty && ready -> "바꾼 설정을 저장하면 켤 수 있습니다."
                                else -> "전달 설정을 마치면 켤 수 있습니다."
                            }, style = MaterialTheme.typography.bodyMedium)
                        }
                        Switch(checked = saved.enabled, onCheckedChange = null, enabled = switchable)
                    }
                    Route(stops, live)
                    Text(when {
                        saved.approvals && saved.cancellations -> "승인과 취소를 전달합니다."
                        saved.approvals -> "승인만 전달합니다."
                        else -> "취소만 전달합니다."
                    }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("최근 발송", style = MaterialTheme.typography.titleLarge)
            Status("마지막 자동 전달", store, AUTO, revision)
            Status("마지막 테스트", store, TEST, revision)
            OutlinedButton(enabled = ready && !dirty && permissions[1] && permissions[2],
                onClick = { action = Action.Test }, modifier = Modifier.fillMaxWidth()) { Text("테스트 문자 보내기") }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))
            Text("전달 설정", style = MaterialTheme.typography.titleLarge)
            if (!editable) {
                Text("설정을 바꾸려면 먼저 자동 전달을 끄세요. 지금 설정은 위 경로에 있습니다.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Group("받는 곳")
                PhoneField("받는 전화번호", recipient) { recipient = it }
                Group("가져올 알림")
                PhoneField("카드사 발신번호", sender) { sender = it }
                PhoneField("두 번째 카드사 발신번호 (선택)", secondSender) { secondSender = it }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("카드사 앱 알림 (선택)", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (cardApp.isEmpty()) "고르지 않음" else activity.appLabel(cardApp),
                            style = MaterialTheme.typography.bodyLarge)
                    }
                    if (cardApp.isNotEmpty()) TextButton(onClick = { cardApp = "" }) { Text("빼기") }
                    TextButton(onClick = { picking = true }) { Text(if (cardApp.isEmpty()) "앱 고르기" else "바꾸기") }
                }
                Group("발송 SIM")
                if (sims.isEmpty()) Text("사용할 수 있는 SIM이 없습니다. SIM과 전화 권한을 확인한 뒤 다시 불러오세요.",
                    style = MaterialTheme.typography.bodyMedium)
                sims.forEach { item ->
                    Row(Modifier.fillMaxWidth().selectable(sim == item.id, role = Role.RadioButton,
                        onClick = { sim = item.id }).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = sim == item.id, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(item.label)
                    }
                }
                TextButton(onClick = reload) { Text("SIM 다시 불러오기") }
                Group("전달할 결제")
                Choice("결제 승인", approvals) { approvals = it }
                Choice("결제 취소", cancellations) { cancellations = it }
                if (!ready) Text("받는 번호와 카드사 번호를 서로 다르게 입력하고, SIM과 전달할 결제를 고르세요.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(enabled = ready && dirty, onClick = { action = Action.Save },
                    modifier = Modifier.fillMaxWidth()) { Text("설정 저장") }
            }
        }
    }

    if (picking) AppPicker(activity, onDismiss = { picking = false }) { cardApp = it; picking = false }

    action?.let { current ->
        val title = when (current) {
            Action.Save -> "전달 설정을 저장할까요?"
            Action.Enable -> "자동 전달을 켤까요?"
            Action.Test -> "테스트 문자를 보낼까요?"
        }
        val senders = listOf(draft.sender, draft.secondSender).filter { it.isNotEmpty() }.joinToString(" · ")
        AlertDialog(onDismissRequest = { action = null }, title = { Text(title) },
            text = { Text("받는 번호  ${draft.recipient}\n카드사 번호  $senders\n" +
                (if (draft.cardApp.isNotEmpty()) "카드사 앱  ${activity.appLabel(draft.cardApp)}\n" else "") + "발송 회선  $simName\n전달 조건  $kinds" +
                if (current == Action.Test) "\n\n보낼 내용\n${store.testText()}\n\n실제 SMS 1건을 발송합니다. 요금이 발생할 수 있습니다." else "") },
            dismissButton = { TextButton(onClick = { action = null }) { Text("닫기") } },
            confirmButton = { TextButton(onClick = {
                action = null
                when (current) {
                    Action.Save -> say(if (store.save(draft)) "설정을 저장했습니다." else "설정을 저장하지 못했습니다. 입력값을 확인해 주세요.")
                    Action.Enable -> say(if (canEnable && store.save(draft.copy(enabled = true))) "자동 전달을 켰습니다."
                        else "자동 전달을 켜지 못했습니다. 권한과 SIM을 확인해 주세요.")
                    Action.Test -> SmsRelay(activity).test(saved)
                }
            }) { Text(when (current) { Action.Save -> "저장"; Action.Enable -> "켜기"; Action.Test -> "발송" }) } })
    }
}

@Composable
private fun PermissionBar(request: () -> Unit, openSettings: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text("문자 수신·발송과 SIM 확인 권한을 허용해야 전달할 수 있습니다.",
                style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = request) { Text("권한 허용") }
                TextButton(onClick = openSettings) { Text("앱 권한 설정") }
            }
        }
    }
}

private class App(val label: String, val packageName: String)

@Suppress("DEPRECATION")
private fun MainActivity.launcherApps(): List<App> =
    packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { App(it.loadLabel(packageManager).toString(), it.activityInfo.packageName) }
        .filter { it.packageName != packageName }.distinctBy { it.packageName }.sortedBy { it.label }

private fun MainActivity.appLabel(app: String): String = try {
    packageManager.getApplicationInfo(app, 0).loadLabel(packageManager).toString()
} catch (_: android.content.pm.PackageManager.NameNotFoundException) {
    "설치되지 않은 앱 ($app)"
}

@Composable
private fun AppPicker(activity: MainActivity, onDismiss: () -> Unit, pick: (String) -> Unit) {
    val apps = remember { activity.launcherApps() }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = apps.filter { it.label.contains(query.trim(), ignoreCase = true) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("결제 알림을 보내는 카드사 앱") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("앱 이름 검색") })
                if (shown.isEmpty()) Text("찾는 앱이 없습니다. 카드사 앱이 설치되어 있는지 확인하세요.",
                    style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { it.packageName }) { app ->
                        Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { pick(app.packageName) }
                            .heightIn(min = 48.dp).padding(vertical = 8.dp)) {
                            Text(app.label, style = MaterialTheme.typography.bodyLarge)
                            Text(app.packageName, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } })
}

private class Stop(val name: String, val value: String, val problem: String? = null,
    val fix: (@Composable () -> Unit)? = null)

// 출발지에서 받는 번호까지 레일로 잇는다. 각 정류장이 자기 구간의 색을 가지며, 끊긴 구간은 빨간색이다.
@Composable
private fun Route(stops: List<Stop>, live: Boolean) {
    Column {
        stops.forEachIndexed { i, stop ->
            val first = i == 0
            val last = i == stops.lastIndex
            val target = when {
                stop.problem != null -> MaterialTheme.colorScheme.error
                live -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outline
            }
            // 켤 때 위에서 아래로 차례로 이어져 신호가 흐르는 방향을 보여 준다.
            val rail by animateColorAsState(target, tween(240, delayMillis = if (live) i * 120 else 0), label = "rail")
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics(mergeDescendants = true) {}) {
                Box(Modifier.width(16.dp).fillMaxHeight()) {
                    Box(Modifier.align(Alignment.TopCenter).padding(top = if (first) 10.dp else 0.dp).width(2.dp)
                        .then(if (last) Modifier.height(10.dp) else Modifier.fillMaxHeight()).background(rail))
                    Box(Modifier.align(Alignment.TopCenter).padding(top = if (last) 3.dp else 4.dp)
                        .size(if (last) 14.dp else 12.dp).background(rail, CircleShape))
                }
                Column(Modifier.weight(1f).padding(start = 14.dp, bottom = if (last) 0.dp else 18.dp)) {
                    Text(stop.name, style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stop.value, style = MaterialTheme.typography.titleMedium.merge(digits))
                    stop.problem?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        stop.fix?.invoke()
                    }
                }
            }
        }
    }
}

@Composable
private fun Group(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun PhoneField(label: String, value: String, update: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 32) update(it) }, modifier = Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, textStyle = LocalTextStyle.current.merge(digits),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
}

@Composable
private fun Choice(label: String, checked: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = update)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null)
        Spacer(Modifier.width(12.dp))
        Text(label)
    }
}

@Composable
private fun Status(label: String, store: RelayStore, kind: String, revision: Int) {
    val time = remember(revision) { store.prefs.getLong("$kind.time", 0) }
    val state = remember(revision) { store.prefs.getString("$kind.state", "").orEmpty() }
    var expired by remember(time, state) { mutableStateOf(false) }
    LaunchedEffect(time, state) {
        if (state == "결과 대기") {
            delay((time + 5 * 60_000 - System.currentTimeMillis()).coerceIn(0L, 300_000L))
            expired = true
        }
    }
    val result = if (expired) "결과 미확인" else state
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (time == 0L) {
            Text("아직 보낸 문자가 없습니다", style = MaterialTheme.typography.bodyLarge)
        } else Row(verticalAlignment = Alignment.Bottom) {
            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time)),
                style = MaterialTheme.typography.bodyLarge.merge(digits), modifier = Modifier.weight(1f))
            Text(result, style = MaterialTheme.typography.titleSmall, color = when {
                result == "발송 성공" -> MaterialTheme.colorScheme.primary
                result.startsWith("실패") -> MaterialTheme.colorScheme.error
                else -> waiting()
            })
        }
    }
}
