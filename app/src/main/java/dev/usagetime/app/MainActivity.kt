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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.usagetime.app.data.UsageTrigger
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
        if (!isChangingConfigurations) UsageTimeApplication.catchUp(this, UsageTrigger.AFTER_EXIT)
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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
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
            model.updateAppQuery("")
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

    val backupDocuments = if (model.selection.destination == Destination.Settings || backupDocumentsOpened) {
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
    val returnFromDetail = { model.navigate(model.detailOrigin) }
    BackHandler(model.selection.detail, onBack = returnFromDetail)
    val reportList = key(model.detailOrigin, model.demo) { rememberLazyListState() }
    val categoryState = key(model.detailOrigin, model.demo) { rememberSaveableStateHolder() }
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
        val parentList = model.parentAppList
        val startupWorkGate = (context.applicationContext as? UsageTimeApplication)?.startupWorkGate
        val initialReportReady = rendered.report != null || model.loadError != null || !s.isReportPage
        val loadingReport = s.isReportPage && (model.permitted || model.demo || rendered.first != null) &&
            rendered.report == null && model.loadError == null
        ReportDrawnWhen {
            model.display.report != null || model.loadError != null || !model.selection.isReportPage
        }
        val openUsageAccess: () -> Unit = {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                )
            } catch (_: Exception) {
                runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            }
        }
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
        val navPages = remember { listOf(Destination.Overview, Destination.Apps, Destination.Compare, Destination.Settings) }
        val navItems = remember { navPages.map { if (it.analysis) "分析" else it.title } }
        val navIcons = remember { listOf(AppIcons.QueryStats, AppIcons.Apps, AppIcons.BarChart, AppIcons.Settings) }
        var analysisPage by rememberSaveable { mutableStateOf(Destination.Compare) }
        if (s.destination.analysis) SideEffect { analysisPage = s.destination }
        val active = if (s.destination == Destination.Desktop) Destination.fromId(desktopParent) else s.destination
        val selectedDestination = navPages.indexOf(if (active.analysis) Destination.Compare else active)
        val navigateTab: (Int) -> Unit = { index ->
            val target = navPages[index]
            model.navigate(if (target.analysis) analysisPage else target)
        }
        var settingsSection by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
        val settingsBack = { settingsSection = null }
        BackHandler(s.destination == Destination.Settings && settingsSection != null, onBack = settingsBack)
        LaunchedEffect(s.destination) {
            if (s.destination != Destination.Settings && s.destination != Destination.Desktop) settingsSection = null
        }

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
                Scaffold(
                    modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding(),
                    containerColor = Color.Transparent,
                    contentColor = c.textStrong,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    snackbarHost = { SnackbarHost(snack) },
                    bottomBar = {
                        if (showDock) {
                            HindsightBottomNavigation(
                                labels = navItems,
                                icons = navIcons,
                                selected = selectedDestination,
                                decorated = !loadingReport,
                                onNavigate = navigateTab
                            )
                        }
                    }
                ) { padding ->
                    val pageBottom = when {
                        showDock -> HindsightSpacing.sm
                        keyboardOpen -> 16.dp
                        else -> WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
                            .asPaddingValues().calculateBottomPadding() + 24.dp
                    }
                    CompositionLocalProvider(LocalPageBottomPadding provides pageBottom) {
                        Row(Modifier.fillMaxSize().padding(bottom = if (showDock) padding.calculateBottomPadding() else 0.dp)) {
                            if (wide) {
                                HindsightNavigationRail(
                                    labels = navItems,
                                    icons = navIcons,
                                    selected = selectedDestination,
                                    decorated = !loadingReport,
                                    onNavigate = navigateTab
                                )
                            }
                            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                                Column(
                                    Modifier.widthIn(max = 1200.dp).fillMaxWidth()
                                        .fillMaxHeight()
                                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                                ) {
                                    HindsightToolbar(
                                        model = model,
                                        titleOverride = if (s.destination == Destination.Settings) settingsSection?.title else null,
                                        showCalendar = (s.destination in listOf(Destination.Overview, Destination.Apps, Destination.Categories)) &&
                                            (model.permitted || model.demo || rendered.report != null),
                                        decorated = !loadingReport,
                                        onCalendar = { datePicker = ReportDateMode.RANGE },
                                        onRefresh = model::refresh,
                                        onBack = when {
                                            s.detail -> returnFromDetail
                                            s.destination == Destination.Settings && settingsSection != null -> settingsBack
                                            s.destination == Destination.Desktop -> returnFromDesktop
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
                                    (model.loadError?.takeIf { rendered.report != null } ?: model.syncError)?.let { error ->
                                        ErrorBanner(
                                            error = error,
                                            onRetry = model::refresh
                                        )
                                    }
                                    if (s.destination.analysis) {
                                        UnderlineTabs(listOf("周期对比", "分类分布"), if (s.destination == Destination.Compare) 0 else 1,
                                            { model.navigate(if (it == 0) Destination.Compare else Destination.Categories) },
                                            Modifier.fillMaxWidth().padding(horizontal = HindsightSpacing.lg))
                                    }
                                    PageEntrance(s.page, s.detail) {
                                        when {
                                            s.destination == Destination.Settings -> SettingsScreen(
                                                section = settingsSection,
                                                onSection = { settingsSection = it },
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
                                            s.destination == Destination.Desktop && model.showDesktopData -> DesktopUsageScreen()
                                            !model.permitted && !model.demo && model.display.first == null ->
                                                PermissionScreen(model, onGrant = openUsageAccess)
                                            model.loadError != null && rendered.report == null ->
                                                ErrorBanner(error = model.loadError.orEmpty(), onRetry = model::reload)
                                            loadingReport && parentList == null -> {
                                                val preview = model.savedTodayPreview()
                                                if (preview == null) ReportLoadingSkeleton()
                                                else SavedTodaySummary(preview, if (s.legacy) "旧版累计" else s.metric.displayLabel)
                                            }
                                            else -> androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                                                isRefreshing = model.busy, onRefresh = model::refresh
                                            ) {
                                                when (s.destination) {
                                                    Destination.Categories -> categoryState.SaveableStateProvider("categories") {
                                                        CategoriesScreen(model, onPickPeriod)
                                                    }
                                                    Destination.Compare -> CompareScreen(model, reportList)
                                                    Destination.Apps -> AppReports(model, reportList, loadingReport,
                                                        openUsageAccess, showDiagnostics, onPickPeriod)
                                                    else -> StatisticsScreen(model, reportList, openUsageAccess, showDiagnostics, onPickPeriod)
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
        }
    }
}

private data class AppDetailPage(val selection: Selection, val data: DisplayData)

@Composable
private fun AppReports(
    model: UsageModel,
    listState: LazyListState,
    loading: Boolean,
    onGrant: () -> Unit,
    onDiagnostics: () -> Unit,
    onPickPeriod: () -> Unit
) {
    val current = model.selection
    val parent = model.parentAppList
    val ranking = if (current.detail) parent?.data else model.display
    val rankingSelection = parent?.selection ?: current
    if (ranking != null) {
        ReportLayer(visible = !current.detail) {
            StatisticsScreen(model, listState, onGrant, onDiagnostics, onPickPeriod, rankingSelection, ranking)
        }
    }

    var previous by remember(ranking, model.demo) { mutableStateOf<AppDetailPage?>(null) }
    val showDetail = current.detail && !loading
    val detail = if (showDetail) {
        val data = model.display
        val page = remember(current, data) { AppDetailPage(current, data) }
        SideEffect {
            previous = page.takeIf {
                ranking != null && current.period == rankingSelection.period &&
                    current.anchor == rankingSelection.anchor && (data.report?.buckets?.size ?: 0) <= 31
            }
        }
        page
    } else previous
    if (detail != null) {
        val selection = detail.selection
        key(selection.period, selection.anchor, selection.grain, selection.custom) {
            val detailState = key(selection.app) { rememberLazyListState() }
            ReportLayer(visible = showDetail) {
                StatisticsScreen(model, detailState, onGrant, onDiagnostics, onPickPeriod, selection, detail.data)
            }
        }
    }
    if (loading) ReportLoadingSkeleton()
}

@Composable
private fun ReportLayer(visible: Boolean, content: @Composable () -> Unit) {
    val semantics = if (visible) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }
    Box(semantics.layout { measurable, constraints ->
        if (visible) {
            val list = measurable.measure(constraints)
            layout(list.width, list.height) { list.place(0, 0) }
        } else {
            layout(constraints.minWidth, constraints.minHeight) {}
        }
    }) { content() }
}

@Composable
internal fun PageEntrance(page: Int, detail: Boolean, content: @Composable () -> Unit) {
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
    LaunchedEffect(progress) {
        if (progress.value < 1f) {
            progress.animateTo(1f, tween(durationMillis = 180, easing = LinearOutSlowInEasing))
        }
    }
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            val remaining = 1f - progress.value
            translationX = horizontal * forward * 18.dp.toPx() * remaining
            translationY = if (horizontal == 0) 8.dp.toPx() * remaining else 0f
            alpha = if (horizontal == 0) 1f - 0.12f * remaining else 1f
        }) { content() }
    }
}
