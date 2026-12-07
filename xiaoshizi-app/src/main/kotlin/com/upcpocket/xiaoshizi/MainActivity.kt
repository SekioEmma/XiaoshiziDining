package com.upcpocket.xiaoshizi

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.upcpocket.app.foodreview.FoodCampus
import com.upcpocket.app.foodreview.ui.FoodReviewComposeScreen
import com.upcpocket.app.foodreview.ui.FoodReviewFeedContent
import com.upcpocket.app.foodreview.ui.FoodStallDetailScreen
import com.upcpocket.app.ui.components.ProvideAdaptiveLayoutInfo
import com.upcpocket.app.ui.theme.UpcPocketTheme
import com.upcpocket.app.xiaoshizi.auth.ui.XiaoshiziAuthScreen
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val appModel: XiaoshiziAppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            UpcPocketTheme {
                ProvideAdaptiveLayoutInfo(Modifier.fillMaxSize()) {
                    XiaoshiziApp(appModel)
                }
            }
        }
    }
}

class XiaoshiziAppModel(application: Application) : AndroidViewModel(application) {
    val backend = BuildConfig.BACKEND_BASE_URL.takeIf { it.isNotBlank() }?.let {
        XiaoshiziBackend(application, it)
    }
    var pendingSchoolLogin: SchoolLogin? by mutableStateOf(null)

    override fun onCleared() {
        backend?.close()
    }
}

private const val FEED_ROUTE = "food"
private const val STALL_ROUTE = "food/stall/{stallId}"
private const val REVIEW_ROUTE = "food/review/{stallId}"
private const val ACCOUNT_ROUTE = "account"
private const val SCHOOL_ROUTE = "account/school"

@Composable
private fun XiaoshiziApp(model: XiaoshiziAppModel) {
    val backend = model.backend
    if (backend == null) {
        UnconfiguredScreen()
        return
    }

    val nav = rememberNavController()
    val store = backend.foodReviewStore
    val session by backend.authRepository.currentSession.collectAsStateWithLifecycle()
    val catalogLoaded by backend.foodLoaded.collectAsStateWithLifecycle()

    LaunchedEffect(backend, session?.user?.id) {
        backend.refreshFood()
    }

    val openAccount = { nav.navigate(ACCOUNT_ROUTE) { launchSingleTop = true } }
    val goBack: () -> Unit = { nav.popBackStack() }
    val openReview: (String) -> Unit = { stallId ->
        nav.navigate("food/review/${Uri.encode(stallId)}")
    }

    NavHost(navController = nav, startDestination = FEED_ROUTE) {
        composable(FEED_ROUTE) {
            FoodFeed(
                backend = backend,
                onOpenStall = { stallId ->
                    store.selectStall(stallId)
                    nav.navigate("food/stall/${Uri.encode(stallId)}")
                },
                onOpenReview = openReview,
                onOpenAccount = openAccount,
            )
        }
        composable(STALL_ROUTE) { entry ->
            val stallId = entry.arguments?.getString("stallId") ?: return@composable
            if (catalogLoaded) {
                LaunchedEffect(stallId) {
                    if (store.selectedStallId.value == null) store.selectStall(stallId)
                }
                val reviewsReady by backend.selectedReviewsReady.collectAsStateWithLifecycle()
                val error by backend.selectedReviewsError.collectAsStateWithLifecycle()
                FoodStallDetailScreen(
                    store = store,
                    onBack = goBack,
                    onOpenCompose = openReview,
                    onOpenAuth = openAccount,
                    reviewsLoaded = reviewsReady,
                    reviewError = error,
                    onRetryReviews = backend::retrySelectedReviews,
                )
            } else {
                LoadingCatalogPage(backend, goBack)
            }
        }
        composable(REVIEW_ROUTE) { entry ->
            val stallId = entry.arguments?.getString("stallId") ?: return@composable
            if (catalogLoaded) {
                FoodReviewComposeScreen(
                    store = store,
                    onBack = goBack,
                    onOpenAuth = openAccount,
                    stallIdOverride = stallId,
                    isPreview = false,
                )
            } else {
                LoadingCatalogPage(backend, goBack)
            }
        }
        composable(ACCOUNT_ROUTE) {
            XiaoshiziAuthScreen(
                authRepository = backend.authRepository,
                onBack = goBack,
                guestIntro = "登录后可以为窗口评分、发表评价和管理自己的点评。",
                guestAction = {
                    TextButton(
                        onClick = { nav.navigate(SCHOOL_ROUTE) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("使用 UPC 学号登录")
                    }
                },
            )
        }
        composable(SCHOOL_ROUTE) {
            SchoolLoginScreen(
                model = model,
                backend = backend,
                onBack = goBack,
                onSignedIn = { nav.popBackStack(ACCOUNT_ROUTE, inclusive = true) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FoodFeed(
    backend: XiaoshiziBackend,
    onOpenStall: (String) -> Unit,
    onOpenReview: (String) -> Unit,
    onOpenAccount: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    val loaded by backend.foodLoaded.collectAsStateWithLifecycle()
    val error by backend.foodError.collectAsStateWithLifecycle()
    val demoCatalog by backend.demoCatalog.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("小石子食堂") },
                actions = {
                    IconButton(onClick = { scope.launch { backend.refreshFood() } }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "刷新窗口点评")
                    }
                    IconButton(onClick = onOpenAccount) {
                        Icon(Icons.Outlined.AccountCircle, contentDescription = "小石子账号")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
        ) {
            if (error != null) {
                Text(
                    text = error.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (loaded) {
                if (demoCatalog) {
                    Text(
                        text = "演示窗口目录，来源待核实",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索餐厅、窗口或评价标签") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                FoodReviewFeedContent(
                    store = backend.foodReviewStore,
                    defaultCampus = FoodCampus.TANGDAOWAN,
                    searchQuery = query,
                    dockClearance = 0.dp,
                    topPadding = 8.dp,
                    onOpenStallDetail = onOpenStall,
                    onOpenCompose = onOpenReview,
                    onOpenAuth = onOpenAccount,
                    onClearSearch = { query = "" },
                    isPreview = false,
                    modifier = Modifier.weight(1f),
                )
            } else if (error == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LoadingCatalogPage(backend: XiaoshiziBackend, onBack: () -> Unit) {
    val error by backend.foodError.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("窗口目录") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val message = error
            if (message == null) {
                CircularProgressIndicator()
            } else {
                Text(message)
                Button(onClick = { scope.launch { backend.refreshFood() } }) { Text("重试") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnconfiguredScreen() {
    Scaffold(topBar = { TopAppBar(title = { Text("小石子食堂") }) }) { padding ->
        Text(
            text = "此安装包尚未配置服务地址",
            modifier = Modifier.padding(padding).padding(16.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SchoolLoginScreen(
    model: XiaoshiziAppModel,
    backend: XiaoshiziBackend,
    onBack: () -> Unit,
    onSignedIn: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val pending = model.pendingSchoolLogin

    fun runAction(action: suspend () -> Unit) {
        busy = true
        status = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                status = failure.message ?: "登录暂不可用，请稍后再试"
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("UPC 学号登录") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("请在学校网页完成认证，随后回到这里确认登录。")
            if (pending == null) {
                Button(
                    enabled = !busy,
                    onClick = {
                        runAction {
                            val flow = backend.startSchoolLogin()
                            openSchoolBrowser(context, flow.url)
                            model.pendingSchoolLogin = flow
                        }
                    },
                ) {
                    Text("前往学校认证")
                }
            } else {
                Button(
                    enabled = !busy,
                    onClick = {
                        runAction {
                            if (backend.completeSchoolLogin(pending)) {
                                model.pendingSchoolLogin = null
                                onSignedIn()
                            } else {
                                status = "学校认证尚未完成，请在浏览器完成后再确认"
                            }
                        }
                    },
                ) {
                    Text("确认登录")
                }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        model.pendingSchoolLogin = null
                        status = null
                    },
                ) {
                    Text("重新开始")
                }
            }
            if (busy) CircularProgressIndicator()
            status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

private fun openSchoolBrowser(context: Context, url: String) {
    val endpoint = runCatching { URI(url) }.getOrNull()
    require(
        endpoint != null && endpoint.scheme == "https" &&
            endpoint.host == "cas.upc.edu.cn" && endpoint.rawPath == "/cas/login" &&
            (endpoint.port == -1 || endpoint.port == 443) &&
            endpoint.rawUserInfo == null && endpoint.rawFragment == null,
    ) {
        "学校认证地址无效"
    }

    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(endpoint.toASCIIString()))
        .addCategory(Intent.CATEGORY_BROWSABLE)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        error("找不到可以打开认证页面的浏览器")
    }
}
