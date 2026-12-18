package soft.eac.agentsclient.ui

import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
import soft.eac.agentsclient.ui.nav.Routes
import soft.eac.agentsclient.ui.skills.SkillsScreen

/**
 * Корень приложения после подключения к серверу: NavHost (chat + заглушки экранов фаз 3–5),
 * ModalNavigationDrawer со списком контекстов ([SidebarContent], ☰ в топбаре чата) и единый
 * [AppViewModel] (фабрика собирает RestClient + MultiagentsApi + WsClient + AppStateStore
 * из настроек).
 */
@Composable
fun AppRoot(
    viewModelStoreOwner: ViewModelStoreOwner,
    settingsRepo: AppSettingsRepository,
    modifier: Modifier = Modifier,
) {
    val settings by settingsRepo.settings.collectAsStateWithLifecycle(initialValue = null)
    val current = settings ?: return
    val serverUrl = current.serverUrl
    val token = current.token

    val viewModel: AppViewModel = remember(serverUrl, token) {
        ViewModelProvider(
            viewModelStoreOwner.viewModelStore,
            createAppViewModelFactory(serverUrl, token),
        )[AppViewModel::class.java]
    }

    val navController = rememberNavController()
    val uiScope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    // Тосты drawer'а (ссылка архива, заглушки экранов) — отдельный SnackbarHost уровня AppRoot.
    val sidebarSnackHost = remember { SnackbarHostState() }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = true, // swipe-to-open
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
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
        Scaffold(
            modifier = modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(sidebarSnackHost) },
        ) { innerPadding ->
            // Открытие drawer'а — перечитать размеры контекстов для бейджей в строках.
            LaunchedEffect(drawerState) {
                snapshotFlow { drawerState.isOpen }.collect { open ->
                    if (open) viewModel.refreshContextSizes()
                }
            }
            NavHost(
                navController = navController,
                startDestination = Routes.CHAT,
                modifier = Modifier.padding(innerPadding),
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
                composable(Routes.SETTINGS) { ScreenStub("Настройки") }
            }
        }
    }
}

/** Заглушка экранов фаз 3–5 (планы/агенты/навыки/настройки). */
@Composable
private fun ScreenStub(title: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.headlineSmall)
        Text(
            text = "Экран в разработке",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Фабрика [AppViewModel]: сетевой граф (scope + RestClient + WsClient + стор + мост порта)
 * живёт вместе с VM и закрывается в onCleared. URL/токен — через провайдеры (смена настроек
 * пересоздаёт remember-ключ в AppRoot).
 */
fun createAppViewModelFactory(serverUrl: String, token: String): ViewModelProvider.Factory {
    val urlProvider: () -> String = { serverUrl }
    val tokenProvider: () -> String? = { token.ifBlank { null } }
    return object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val rest = RestClient(urlProvider, tokenProvider)
            val api = MultiagentsApi(rest)
            val ws = WsClient(urlProvider, tokenProvider, scope)
            val store = AppStateStore(
                api = api,
                wsSender = WsSender { msg ->
                    val r = ws.send(msg)
                    SendOutcome(delivered = r.delivered, evictedOlder = r.evictedOlder)
                },
                scope = scope,
            )
            val bridge = WsClientBridge(ws, scope)
            val vm = AppViewModel(store = store, ws = bridge, api = api)
            vm.graphCloser = {
                bridge.close()
                scope.cancel()
            }
            return vm as T
        }

        override fun <T : ViewModel> create(modelClass: Class<T>): T = create(modelClass, CreationExtras.Empty)
    }
}