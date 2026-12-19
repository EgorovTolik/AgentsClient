package soft.eac.agentsclient.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.cache.AppDataCache
import soft.eac.agentsclient.data.net.ApiError
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.RestClient
import soft.eac.agentsclient.data.net.WsClient
import soft.eac.agentsclient.data.repo.AppStateStore
import soft.eac.agentsclient.data.repo.SendOutcome
import soft.eac.agentsclient.data.repo.WsSender
import soft.eac.agentsclient.data.settings.AppSettingsRepository
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.domain.WsClientBridge
import soft.eac.agentsclient.ui.chat.ChatScreen
import soft.eac.agentsclient.ui.chat.SidebarContent
import soft.eac.agentsclient.ui.agents.AgentsScreen
import soft.eac.agentsclient.ui.learning.LearningDetailScreen
import soft.eac.agentsclient.ui.learning.LearningScreen
import soft.eac.agentsclient.ui.mistakes.MistakesScreen
import soft.eac.agentsclient.ui.nav.Routes
import soft.eac.agentsclient.ui.settings.SettingsScreen
import soft.eac.agentsclient.ui.skills.SkillsScreen
import soft.eac.agentsclient.ui.theme.LocalSemanticColors
import java.util.concurrent.atomic.AtomicLong

/** Пункт нижнего NavigationBar: маршрут-вкладка + подпись + иконка (R1: Material Icons). */
private data class BottomTab(val route: String, val label: String, val icon: ImageVector)

/** 5 вкладок bottom-бара (Чат стартовый; порядок — по M3-гайду ≤5 пунктов). */
private val BOTTOM_TABS = listOf(
    BottomTab(Routes.CHAT, "Чат", Icons.Filled.Forum),
    BottomTab(Routes.AGENTS, "Агенты", Icons.Filled.SmartToy),
    BottomTab(Routes.SKILLS, "Навыки", Icons.Filled.Bolt),
    BottomTab(Routes.TRAINING, "Обучение", Icons.Filled.School),
    BottomTab(Routes.SETTINGS, "Настройки", Icons.Filled.Settings),
)

/**
 * Корень приложения после подключения к серверу: NavHost + нижний NavigationBar
 * (5 вкладок: Чат/Агенты/Навыки/Обучение/Настройки; вложенные роуты бар скрывают),
 * ModalNavigationDrawer ТОЛЬКО у чата — список контекстов ([SidebarContent], ☰ в топбаре чата;
 * секции разделов переехали в бар), единый [AppViewModel] (фабрика собирает RestClient +
 * MultiagentsApi + WsClient + AppStateStore из настроек) и глобальный error-overlay
 * серверных ошибок (WP-5.2; web useErrorOverlay).
 */
@Composable
fun AppRoot(
    viewModelStoreOwner: ViewModelStoreOwner,
    settingsRepo: AppSettingsRepository,
    /** Выход из подключения (Настройки → «Выйти»): стирает креды, RootApp → ConnectScreen. */
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by settingsRepo.settings.collectAsStateWithLifecycle(initialValue = null)
    val current = settings ?: return
    val serverUrl = current.serverUrl
    val token = current.token

    // Сигнал «токен мёртв» (reauth-bootstrap ответил 401): показываем ConnectScreen
    // с ошибкой вместо молчаливого цикла реконнектов.
    var authRejected by remember { mutableStateOf(false) }

    // Скоуп wiring-callback'ов фабрики (персист ротированного токена, сигнал reject'а).
    val wiringScope = rememberCoroutineScope()

    // Офлайн-кэш чатов (фидбек владельца 19 дек): файлы в filesDir приложения;
    // один экземпляр на композицию, фабрика прокидывает его в AppStateStore.
    val appContext = LocalContext.current.applicationContext
    val appDataCache = remember { AppDataCache(appContext.filesDir) }

    val viewModel: AppViewModel = remember(serverUrl, token) {
        ViewModelProvider(
            viewModelStoreOwner.viewModelStore,
            createAppViewModelFactory(
                serverUrl = serverUrl,
                token = token,
                persistToken = { fresh -> wiringScope.launch { settingsRepo.save(serverUrl, fresh) } },
                onTokenRejected = { wiringScope.launch { authRejected = true } },
                dataCache = appDataCache,
            ),
        )[AppViewModel::class.java]
    }

    // Живые креды на уже созданном VM: remember(serverUrl, token) пересоздаёт фабрику, но
    // ViewModelProvider с тем же store возвращает КЭШИРОВАННЫЙ VM — фабрика не вызывается,
    // и creds-holder живого WsClient/RestClient остаётся со значениями первого создания
    // (в т.ч. пустого эмисса DataStore → «Unable to resolve host»). Явно пушим актуальные
    // значения из настроек; идентичный holder'у no-op (см. sink фабрики).
    LaunchedEffect(serverUrl, token) {
        viewModel.updateCredentials(serverUrl, token)
    }

    val navController = rememberNavController()
    val uiScope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    // Текущий маршрут → видимость bottom-бара (только tab-root'ы; вложенные экраны
    // training-detail/mistakes и т.п. — системный back, без бара) и подсветка выбранной вкладки.
    val backStackEntry by navController.currentBackStackEntryAsState()
    // Route-паттерн текущего destination («chat», «training/{agentId}», …) — сравнение
    // с TAB_ROOTS решает и видимость бара, и подсветку выбранной вкладки.
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = Routes.isTabRoot(currentRoute)

    /**
     * Выбор вкладки: launchSingleTop (повторный тап — no-op) + popUpTo(startDestination,
     * inclusive=false) + restoreState/saveState — состояние каждой вкладки сохраняется
     * при переключении (стандартный M3 bottom-navigation паттерн).
     */
    fun selectTab(route: String) {
        navController.navigate(route) {
            launchSingleTop = true
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            restoreState = true
        }
    }

    // Ширина drawer'а: clamp min(320dp, 85% ширины экрана) — адаптив под узкие телефоны.
    val drawerWidth = (LocalConfiguration.current.screenWidthDp.dp * 0.85f).coerceAtMost(320.dp)
    // Тосты drawer'а (ссылка архива, заглушки экранов) — отдельный SnackbarHost уровня AppRoot.
    val sidebarSnackHost = remember { SnackbarHostState() }

    // Видимость клавиатуры (ime-инсеты): при открытой клавиатуре NavigationBar скрываем
    // из layout — он и так полностью перекрыт клавиатурой, а его зарезервированная
    // полоса добавлялась бы к imePadding «поле высоко» + пустая лента между полем и
    // клавиатурой (фидбек владельца 19 дек). Подписка через LocalView: Compose-инсеты
    // не реактивны сами по себе.
    var imeVisible by remember { mutableStateOf(false) }
    // Слушатель вешаем на контент-рут активности (DecorView-потомок): именно туда
    // диспатчатся WindowInsets; LocalView/ComposeView получает их только через внутренний
    // watcher Compose, который публично не observ'ит.
    val rootView = LocalView.current.rootView
    DisposableEffect(rootView) {
        val contentRoot: android.view.View =
            rootView.findViewById(android.R.id.content) ?: rootView
        // Прежний слушатель сохраняем и восстанавливаем в onDispose (ревью 19 дек №4).
        // Публичного геттера у View нет (только setter) — читаем поле рефлексией; если
        // фреймворк скроет его — previous=null и onDispose просто снимает наш слушатель
        // (поведение как раньше, деградация мягкая).
        val previous = contentRoot.previousApplyWindowInsetsListener()
        val listener = android.view.View.OnApplyWindowInsetsListener { _, insets ->
            val bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
            val visible = bottom > 0
            if (visible != imeVisible) imeVisible = visible
            insets
        }
        contentRoot.setOnApplyWindowInsetsListener(listener)
        contentRoot.requestApplyInsets()
        onDispose { contentRoot.setOnApplyWindowInsetsListener(previous) }
    }


    // ---------- Error-overlay (WP-5.2; web hooks/useErrorOverlay.ts) ----------
    // Серверные {type:"error"} видны на всех экранах: стек карточек bottom-end с автоскрытием ~5с.
    // Дублирование с чатом снято: error-тост из ChatScreen убран — показывает только overlay.
    var overlayErrors by remember { mutableStateOf<List<OverlayError>>(emptyList()) }
    val overlaySeq = remember { AtomicLong(0) }
    LaunchedEffect(Unit) {
        viewModel.errors.collect { text ->
            val id = overlaySeq.incrementAndGet()
            overlayErrors = overlayErrors + OverlayError(id, text)
            launch {
                delay(ERROR_OVERLAY_TIMEOUT_MS)
                overlayErrors = overlayErrors.filterNot { it.id == id }
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            // Drawer — только у чата (список контекстов): на других вкладках/детали swipe-off.
            gesturesEnabled = currentRoute == Routes.CHAT,
            drawerContent = {
                ModalDrawerSheet(modifier = Modifier.width(drawerWidth)) {
                    SidebarContent(
                        viewModel = viewModel,
                        onNavigate = { route ->
                            navController.navigate(route)
                            uiScope.launch { drawerState.close() }
                        },
                        onCloseDrawer = { uiScope.launch { drawerState.close() } },
                        onToast = { msg -> uiScope.launch { sidebarSnackHost.showSnackbar(msg) } },
                    )
                }
            },
        ) {
            // Insets НЕ потребляем: у каждого экрана NavHost свой Scaffold + TopAppBar
            // (штатный edge-to-edge), а ModalDrawerSheet сам применяет DrawerDefaults.
            // systemBars-паддинг здесь дублировал бы их отступы («воздух» сверху в чате).
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                snackbarHost = { SnackbarHost(sidebarSnackHost) },
                bottomBar = {
                    if (showBottomBar && !imeVisible) {
                        NavigationBar {
                            BOTTOM_TABS.forEach { tab ->
                                NavigationBarItem(
                                    selected = currentRoute == tab.route,
                                    onClick = { selectTab(tab.route) },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    // Подпись на шаг меньше дефолтной labelMedium (фидбек владельца 19 дек).
                                    label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                // Открытие drawer'а — перечитать размеры контекстов для бейджей в строках.
                LaunchedEffect(drawerState) {
                    snapshotFlow { drawerState.isOpen }.collect { open ->
                        if (open) viewModel.refreshContextSizes()
                    }
                }
                // imePadding: при открытой клавиатуре область контента (NavHost) поднимается
                // её верх — поле ввода чата садится прямо над клавиатурой без зазоров.
                // Иначе вложенные Scaffolds вычитают инсеты дважды от разных баз (окно vs
                // зона над NavigationBar) — «поле высоко» + пустая полоса (фидбек владельца).
                NavHost(
                    navController = navController,
                    startDestination = Routes.CHAT,
                    modifier = Modifier.padding(innerPadding).imePadding(),
                ) {
                    composable(Routes.CHAT) {
                        ChatScreen(
                            viewModel = viewModel,
                            onMenuClick = { uiScope.launch { drawerState.open() } },
                        )
                    }
                    composable(Routes.AGENTS) {
                        AgentsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.SKILLS) {
                        SkillsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onLogout = onLogout,
                        )
                    }
                    // ---------- Обучение (WP-6.1; web #/training/:agentId/:sessionId) ----------
                    composable(Routes.TRAINING) {
                        LearningScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.TRAINING_AGENT) { entry ->
                        val agentId = entry.arguments?.getString(Routes.ARG_AGENT_ID).orEmpty()
                        LearningScreen(
                            viewModel = viewModel,
                            initialAgentId = agentId,
                            onOpenSession = { sessionId ->
                                navController.navigate(Routes.trainingDetail(agentId, sessionId))
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.TRAINING_DETAIL) { entry ->
                        val agentId = entry.arguments?.getString(Routes.ARG_AGENT_ID).orEmpty()
                        val sessionId = entry.arguments?.getString(Routes.ARG_SESSION_ID).orEmpty()
                        LearningDetailScreen(
                            viewModel = viewModel,
                            agentId = agentId,
                            sessionId = sessionId,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    // ---------- Работа над ошибками (WP-6.2; web #/mistakes/:ctxId) ----------
                    composable(Routes.MISTAKES) { entry ->
                        val ctxId = entry.arguments?.getString(Routes.ARG_CTX_ID).orEmpty()
                        MistakesScreen(
                            viewModel = viewModel,
                            analyzedCtxId = ctxId,
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }
        }

        // Ошибочные карточки поверх всего контента (bottom-end, как web fixed-оверлей).
        ErrorOverlayHost(
            errors = overlayErrors,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
}

/** Карточка error-overlay (web useErrorOverlay: unique id + автоскрытие по таймеру). */
private data class OverlayError(val id: Long, val text: String)

/** Автоскрытие ошибки (web useErrorOverlay: timeoutMs = 5000). */
internal const val ERROR_OVERLAY_TIMEOUT_MS = 5_000L

/** Стек ошибок bottom-end поверх всего приложения. */
@Composable
private fun ErrorOverlayHost(
    errors: List<OverlayError>,
    modifier: Modifier = Modifier,
) {
    if (errors.isEmpty()) return
    val semantic = LocalSemanticColors.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        errors.forEach { err ->
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.error),
                tonalElevation = 3.dp,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.widthIn(max = 360.dp).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = "Ошибка",
                        tint = semantic.error,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = err.text,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 4,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Текст ошибки подключения при мёртвом токене (reauth-bootstrap 401). */
internal const val TOKEN_REJECTED_MESSAGE = "Сервер отклонил токен. Введите URL и токен заново"

/** Актуальные креды подключения: reauth-wiring атомарно подменяет токен (ротация). */
internal data class ServerCredentials(val serverUrl: String, val token: String)

/**
 * Фабрика [AppViewModel]: сетевой граф (scope + RestClient + WsClient + стор + мост порта)
 * живёт вместе с VM и закрывается в onCleared. URL/токен — через провайдеры-holders
 * ([ServerCredentials]): wiring-reauth пишет туда ротированный токен, WS/REST следующие
 * попытки подхватывают его синхронно (зеркало web: currentAuthToken() + initAuthToken()
 * перед каждым реконнектом).
 *
 * Bootstrap-семантика (§2.1 mobile-api-guide.md):
 * - на старте — bootstrap?token=<сохранённый>: успех с токеном → принять свежий (ранняя
 *   ловля ротации); {token:null} или любая ошибка (auth выключен / сервер недоступен) —
 *   НЕ ломаем подключение: фолбэк на сырой токен (документированный выбор);
 * - реauth-хук WsClient.onTokenSuspect (≥2 эпизода close-before-open подряд):
 *   bootstrap → успех: сохранить новый токен (persistToken в DataStore + creds-holder,
 *   следующая попытка connect пересоберёт сессию с новым токеном — семантика web
 *   «resolve fresh token перед ретраем»); ApiError(401): токен мёртв → onTokenRejected;
 *   сетевая ошибка — проглотить, обычный backoff-цикл продолжается.
 */
fun createAppViewModelFactory(
    serverUrl: String,
    token: String,
    /** Сохранить ротированный токен (DataStore). По умолчанию — no-op (тесты/превью). */
    persistToken: (String) -> Unit = {},
    /** Токен отклонён сервером (bootstrap 401) — показать экран подключения с ошибкой. */
    onTokenRejected: () -> Unit = {},
    /**
     * Офлайн-кэш чатов (фидбек владельца 19 дек): прокидывается в AppStateStore
     * (восстановление холодного старта + персист). null — кэш выключен (тесты/превью).
     */
    dataCache: AppDataCache? = null,
): ViewModelProvider.Factory {
    // Актуальные креды: провайдеры читают holder, reauth-хук пишет свежий токен.
    val creds = java.util.concurrent.atomic.AtomicReference(ServerCredentials(serverUrl, token))
    val urlProvider: () -> String = { creds.get().serverUrl }
    val tokenProvider: () -> String? = { creds.get().token.ifBlank { null } }
    return object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val rest = RestClient(urlProvider, tokenProvider)
            val api = MultiagentsApi(rest)
            val ws = WsClient(urlProvider, tokenProvider, scope)

            /** Принять свежий bootstrap-токен: creds-holder + персист в настройки. */
            fun adoptFresh(fresh: String) {
                if (fresh.isBlank() || fresh == creds.get().token) return
                creds.set(creds.get().copy(token = fresh))
                persistToken(fresh)
            }

            // ---------- Bootstrap на старте (§2.1 гайда) ----------
            // Успех с токеном → принять (ранняя ловля ротации, сервер уже ротировал
            // authToken после сохранения токена). {token:null} — auth выключен,
            // 401/сеть — НЕ ломаем подключение: фолбэк на сырой токен как раньше.
            scope.launch {
                val fresh = runCatching { api.bootstrap() }.getOrNull() ?: return@launch
                adoptFresh(fresh)
            }

            // ---------- Reauth-хук (web iter4 #3): suspect-токен → bootstrap заново ----------
            ws.onTokenSuspect = {
                val r = runCatching { api.bootstrap() }
                if (r.isSuccess) {
                    // Успех с токеном → сохранить; {token:null} (auth выключен) — no-op.
                    r.getOrNull()?.let(::adoptFresh)
                } else {
                    val e = r.exceptionOrNull()
                    if (e is ApiError && e.status == 401) {
                        // Токен мёртв: сигнал «токен отклонён» вместо молчаливого цикла.
                        onTokenRejected()
                    } else {
                        // Сетевая ошибка/прочее — обычный backoff-цикл продолжится.
                        android.util.Log.d("AppRoot", "Reauth-bootstrap не удался, продолжаем backoff: ${e?.message}")
                    }
                }
            }
            val store = AppStateStore(
                api = api,
                wsSender = WsSender { msg ->
                    val r = ws.send(msg)
                    SendOutcome(delivered = r.delivered, evictedOlder = r.evictedOlder)
                },
                scope = scope,
                dataCache = dataCache,
            )
            val bridge = WsClientBridge(ws, scope)
            val vm = AppViewModel(
                store = store,
                ws = bridge,
                api = api,
                // Живое обновление кредов (AppRoot.updateCredentials): тот же creds-holder,
                // что читают urlProvider/tokenProvider. Без изменений — no-op (гонка первого
                // эмисса/повторные сохранения); иначе подменяем креды и пересобираем WS-сессию
                // под новый адрес (reconnectNow: cancel сокета + сброс backoff, сл. попытка
                // перечитает провайдеры). Пустой URL не трогаем — AppRoot живёт только при
                // isConfigured, а мусорный base лишь запечатал бы holder.
                credentialsSink = { url, newToken ->
                    val cur = creds.get()
                    if (url.isNotBlank() && (url != cur.serverUrl || newToken != cur.token)) {
                        creds.set(ServerCredentials(url, newToken))
                        ws.reconnectNow()
                    }
                },
            )
            vm.graphCloser = {
                bridge.close()
                scope.cancel()
            }
            return vm as T
        }

        override fun <T : ViewModel> create(modelClass: Class<T>): T = create(modelClass, CreationExtras.Empty)
    }
}
/**
 * Текущий слушатель inset'ов view через reflection (`View.mOnApplyWindowInsetsListener` —
 * публичного геттера у setter'а нет). Если поле скрыто/переименовано — null, и
 * вызывающий код восстановит «ничего» (см. DisposableEffect в [AppRoot]).
 */
private fun android.view.View.previousApplyWindowInsetsListener(): android.view.View.OnApplyWindowInsetsListener? =
    runCatching {
        val f = android.view.View::class.java.getDeclaredField("mOnApplyWindowInsetsListener")
        f.isAccessible = true
        f.get(this) as? android.view.View.OnApplyWindowInsetsListener
    }.onFailure { t ->
        // Hidden-API-блок/переименование поля ожидаемо возможен: деградация мягкая
        // (previous=null → onDispose снимет нашего слушателя). Логируем для диагностики (F-13).
        android.util.Log.d("AppRoot", "insets-listener restore unavailable: ${t.message}")
    }.getOrNull()
