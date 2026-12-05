package dev.usagetime.app

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.usagetime.core.ClockSampling
import dev.usagetime.core.Dates
import dev.usagetime.core.Period
import dev.usagetime.core.Signal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val observationId = java.util.UUID.randomUUID().toString()
    private var widgetNavigation by mutableStateOf<WidgetNavigation?>(null)

    private fun observe(signal: Signal) {
        val app = application as UsageTimeApplication
        val clock = ClockSampling.capture(
            System::currentTimeMillis,
            android.os.SystemClock::elapsedRealtime,
            Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1).toString()
        )
        val at = clock.wall
        val interactive = getSystemService(android.os.PowerManager::class.java).isInteractive
        val locked = getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        val activityName = this@MainActivity.javaClass.name
        app.observationScope.launch {
            runCatching {
                app.store.ownEvent(
                    signal,
                    activityName,
                    "${app.processSession}/$observationId",
                    at,
                    interactive,
                    locked,
                    app.processSession,
                    app.processStartedAt,
                    clock
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as UsageTimeApplication).activityVisible()
    }

    override fun onResume() {
        super.onResume()
        observe(Signal.RESUME)
    }

    override fun onPause() {
        observe(Signal.PAUSE)
        super.onPause()
    }

    override fun onStop() {
        observe(Signal.STOP)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        observe(if (hasFocus) Signal.FOCUS_GAIN else Signal.FOCUS_LOSS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        (application as UsageTimeApplication).startupWorkGate.activityStarted()
        enableEdgeToEdge()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        widgetNavigation = widgetNavigation(intent)
        setContent { UsageApp(widgetNavigation = widgetNavigation) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        widgetNavigation = widgetNavigation(intent)
    }

    private fun widgetNavigation(intent: Intent): WidgetNavigation? {
        if (!intent.hasExtra(UsageWidgetProvider.EXTRA_PAGE)) return null
        return WidgetNavigation(
            page = intent.getIntExtra(UsageWidgetProvider.EXTRA_PAGE, 0).let { if (it == 1 || it == 4) it else 0 },
            app = intent.getStringExtra(UsageWidgetProvider.EXTRA_APP),
            week = intent.getBooleanExtra(UsageWidgetProvider.EXTRA_WEEK, false),
            request = System.nanoTime()
        )
    }
}

data class WidgetNavigation(val page: Int, val app: String?, val week: Boolean, val request: Long)

@Composable
fun UsageApp(model: UsageModel = viewModel(), widgetNavigation: WidgetNavigation? = null) {
    var safetyDialog by remember { mutableStateOf(false) }
    var diagnosticText by remember { mutableStateOf<String?>(null) }
    var backupDocumentsOpened by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val dark = model.appearance == "dark" || (model.appearance == "system" && systemDark)

    LaunchedEffect(widgetNavigation) {
        widgetNavigation?.let { destination ->
            if (model.demo) model.useDemo(false)
            model.change {
                it.copy(
                    page = destination.page,
                    anchor = Dates.date(System.currentTimeMillis(), model.zone),
                    period = if (destination.week) Period.DAYS7 else Period.TODAY,
                    detail = destination.app != null,
                    app = destination.app,
                    query = ""
                )
            }
        }
    }

    LaunchedEffect(dark) {
        (context as? ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = if (dark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            },
            navigationBarStyle = if (dark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            }
        )
    }

    val backupDocuments = if (model.selection.page == 3 || backupDocumentsOpened) {
        // Keep pending picker results registered across tab changes and activity recreation.
        if (!backupDocumentsOpened) SideEffect { backupDocumentsOpened = true }
        rememberBackupDocuments(model)
    } else null

    DisposableEffect(lifecycle, model) {
        // Adding the observer to an already resumed Activity delivers the initial ON_RESUME too.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) model.refreshOnResume()
            if (event == Lifecycle.Event.ON_STOP) model.releaseIconCache()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(lifecycle, model) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(60_000)
                model.refreshTimeContext()
            }
        }
    }
    LaunchedEffect(model.message) {
        model.message?.let {
            snack.showSnackbar(it)
            model.message = null
        }
    }
    val returnToApps = { model.navigate(1) }
    BackHandler(model.selection.detail, onBack = returnToApps)
    var desktopParent by rememberSaveable { mutableIntStateOf(0) }
    val currentPage = model.selection.page
    if (currentPage == 0 || currentPage == 3) SideEffect { desktopParent = currentPage }
    val returnFromDesktop = { model.navigate(desktopParent) }
    BackHandler(currentPage == 5, onBack = returnFromDesktop)

    HindsightTheme(dark = dark) {
        val c = hindsightColors()
        if (safetyDialog) StorageSafetyDialog(model) { safetyDialog = false }
        diagnosticText?.let { text -> DiagnosticDialog(text) { diagnosticText = null } }

        val s = model.selection
        var datePicker by rememberSaveable(s.page, s.detail, s.app) { mutableStateOf<ReportDateMode?>(null) }
        val onPickPeriod = { datePicker = reportDateMode(s.period) }
        datePicker?.let { mode ->
            ReportDateDialog(model, mode, onDismiss = { datePicker = null })
        }
        val rendered = model.display
        val startupWorkGate = (context.applicationContext as? UsageTimeApplication)?.startupWorkGate
        val initialReportReady = rendered.report != null || model.loadError != null || !s.isReportPage
        val loadingReport = s.isReportPage && (model.permitted || model.demo || rendered.first != null) &&
            rendered.report == null && model.loadError == null
        ReportDrawnWhen {
            model.display.report != null || model.loadError != null || !model.selection.isReportPage
        }
        val openUsageAccess = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        val showDiagnostics: () -> Unit = {
            scope.launch {
                try {
                    val cache = model.store.reportCacheStats()
                    val summary = UsagePresentation.diagnosticsSummary(
                        lastLoadMillis = model.lastLoadMillis,
                        lastCpuDrawMillis = model.lastCpuDrawMillis,
                        hits = cache.hits,
                        misses = cache.misses,
                        entries = cache.entries,
                        estimatedBytes = cache.estimatedBytes
                    )
                    diagnosticText = (listOf(summary) + model.store.diagnostics().map {
                        "${it.time} ${it.code}\n${it.detail}"
                    }).joinToString("\n\n")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    model.message = "诊断暂时无法读取：${e.message}"
                }
            }
        }
        val (navPages, navItems, navIcons) = remember {
            val entries = buildList {
                add(Triple(0, "总览", AppIcons.QueryStats))
                add(Triple(1, "应用", AppIcons.Apps))
                add(Triple(2, "对比", AppIcons.BarChart))
                add(Triple(4, "分类", AppIcons.PieChart))
                add(Triple(3, "设置", AppIcons.Settings))
            }
            Triple(entries.map { it.first }, entries.map { it.second }, entries.map { it.third })
        }
        val selectedDestination = navPages.indexOf(if (s.page == 5) desktopParent else s.page)

        HindsightBackdrop {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        drawContent()
                        model.reportDrawn(rendered)
                        if (initialReportReady) startupWorkGate?.firstReportDrawn()
                    }
            ) {
                val wide = maxWidth >= 720.dp
                val ime = WindowInsets.ime
                val density = LocalDensity.current
                val keyboardOpen by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
                val showDock = !wide && !keyboardOpen
                val backdrop = if (showDock && !loadingReport) rememberDockBackdrop() else null
                Scaffold(
                    modifier = Modifier.observeDockInteraction(backdrop)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding(),
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    snackbarHost = { SnackbarHost(snack) },
                    bottomBar = {
                        if (showDock) {
                            HindsightBottomNavigation(
                                labels = navItems,
                                icons = navIcons,
                                selected = selectedDestination,
                                decorated = !loadingReport,
                                backdrop = backdrop,
                                onNavigate = { model.navigate(navPages[it]) }
                            )
                        }
                    }
                ) { padding ->
                    val pageBottom = when {
                        showDock -> padding.calculateBottomPadding() + 14.dp
                        keyboardOpen -> 16.dp
                        else -> WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
                            .asPaddingValues().calculateBottomPadding() + 24.dp
                    }
                    CompositionLocalProvider(LocalPageBottomPadding provides pageBottom) {
                        Row(Modifier.fillMaxSize().recordDockBackdrop(backdrop)) {
                            if (wide) {
                                HindsightNavigationRail(
                                    labels = navItems,
                                    icons = navIcons,
                                    selected = selectedDestination,
                                    decorated = !loadingReport,
                                    onNavigate = { model.navigate(navPages[it]) }
                                )
                            }
                            Column(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                                    .widthIn(max = 900.dp)
                            ) {
                                HindsightToolbar(
                                    model = model,
                                    showCalendar = !s.detail && (s.page < 2 || s.page == 4) &&
                                        (model.permitted || model.demo || rendered.report != null),
                                    decorated = !loadingReport,
                                    onCalendar = { datePicker = ReportDateMode.RANGE },
                                    onRefresh = model::refresh,
                                    onBack = when {
                                        s.detail -> returnToApps
                                        s.page == 5 -> returnFromDesktop
                                        else -> null
                                    }
                                )
                                Box(Modifier.fillMaxWidth().height(2.dp)) {
                                    if (model.computing && !loadingReport) {
                                        LinearProgressIndicator(
                                            Modifier.fillMaxSize(),
                                            color = c.accent,
                                            trackColor = Color.Transparent
                                        )
                                    }
                                }
                                (model.loadError ?: model.syncError)?.let { error ->
                                    ErrorBanner(
                                        error = error,
                                        onRetry = model::refresh
                                    )
                                }
                                PageEntrance(s.page, s.detail, backdrop) {
                                    when {
                                        s.page == 3 -> SettingsScreen(
                                            model = model,
                                            onPermission = openUsageAccess,
                                            onExport = checkNotNull(backupDocuments).export,
                                            onImport = backupDocuments.importBackup,
                                            onCsv = backupDocuments.csv,
                                            onDiagnostics = showDiagnostics,
                                            onRebuild = model::rebuildHistory,
                                            onSafety = {
                                                model.updateSafetyInfo()
                                                safetyDialog = true
                                            },
                                            onCompressedExport = backupDocuments.compressedExport
                                        )
                                        s.page == 5 && model.showDesktopData -> DesktopUsageScreen()
                                        !model.permitted && !model.demo && model.display.first == null ->
                                            PermissionScreen(model, onGrant = openUsageAccess)
                                        loadingReport -> {
                                            val preview = model.savedTodayPreview()
                                            if (preview == null) ReportLoadingSkeleton()
                                            else SavedTodaySummary(preview, if (s.legacy) "旧版累计" else s.metric.label)
                                        }
                                        s.page == 4 -> CategoriesScreen(model, onPickPeriod)
                                        s.page == 2 -> CompareScreen(model)
                                        else -> StatisticsScreen(model, openUsageAccess, showDiagnostics, onPickPeriod)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Only the current page is composed, so a rapid tab change cannot leave a stale page interactive. */
@Composable
internal fun PageEntrance(page: Int, detail: Boolean, backdrop: DockBackdrop? = null, content: @Composable () -> Unit) {
    val destination = page to detail
    var previous by remember { mutableStateOf(destination) }
    val horizontal = remember(destination) {
        when {
            detail && !previous.second -> 1
            !detail && previous.second -> -1
            else -> 0
        }
    }
    val progress = remember(destination) {
        Animatable(if (previous == destination || !ValueAnimator.areAnimatorsEnabled()) 1f else 0f)
    }
    SideEffect { previous = destination }
    val currentBackdrop by rememberUpdatedState(backdrop)
    LaunchedEffect(progress) {
        if (progress.value < 1f) {
            val animate: suspend () -> Unit = {
                progress.animateTo(1f, tween(durationMillis = 180, easing = LinearOutSlowInEasing))
            }
            val glass = currentBackdrop
            if (glass != null) glass.duringPageMotion(animate) else animate()
        }
    }
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            val remaining = 1f - progress.value
            translationX = horizontal * forward * 18.dp.toPx() * remaining
            translationY = if (horizontal == 0) 8.dp.toPx() * remaining else 0f
            alpha = 1f - 0.12f * remaining
        }) { content() }
    }
}
