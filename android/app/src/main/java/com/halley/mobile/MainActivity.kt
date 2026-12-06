@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.halley.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (AppSettings(this).dailyScanEnabled) ScanScheduler.schedule(this)
        requestNotificationPermissionOnce()
        setContent { HalleyTheme { HalleyApp() } }
    }

    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("halley_settings", MODE_PRIVATE)
        if (prefs.getBoolean("notification_permission_asked", false)) return
        prefs.edit().putBoolean("notification_permission_asked", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4102)
    }
}

enum class MainTab(val label: String, val icon: ImageVector) {
    Dashboard("Panel", Icons.Outlined.Dashboard),
    Scan("Tarama", Icons.Outlined.TravelExplore),
    Stocks("Hisseler", Icons.Outlined.Insights),
    News("Haberler", Icons.Outlined.Newspaper),
    Portfolio("Portföy", Icons.Outlined.AccountBalanceWallet)
}

@Composable
fun HalleyApp(vm: HalleyViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(MainTab.Dashboard) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var portfolioPage by rememberSaveable { mutableStateOf(0) }
    val detail by vm.detail.collectAsState()
    val online by vm.online.collectAsState()
    val message by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        val text = message ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.consumeMessage()
    }
    BackHandler(enabled = detail != null || showSettings || tab != MainTab.Dashboard) {
        when {
            detail != null -> vm.closeDetail()
            showSettings -> showSettings = false
            else -> tab = MainTab.Dashboard
        }
    }

    val title = when {
        detail != null -> detail!!.ticker
        showSettings -> "Ayarlar"
        else -> if (tab == MainTab.Dashboard) "Halley" else tab.label
    }
    val showBack = detail != null || showSettings

    Scaffold(
        containerColor = HalleyColors.Background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (showBack) IconButton(onClick = { if (detail != null) vm.closeDetail() else showSettings = false }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri")
                    }
                },
                actions = {
                    if (!online) Icon(Icons.Outlined.WifiOff, contentDescription = "Çevrimdışı", tint = HalleyColors.Warning)
                    if (!showSettings && detail == null) IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Ayarlar")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = HalleyColors.Background,
                    titleContentColor = HalleyColors.TextPrimary,
                    navigationIconContentColor = HalleyColors.TextPrimary,
                    actionIconContentColor = HalleyColors.TextSecondary
                )
            )
        },
        bottomBar = {
            if (!showBack) {
                NavigationBar(containerColor = HalleyColors.Surface) {
                    MainTab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item,
                            onClick = { tab = item },
                            icon = { Icon(item.icon, contentDescription = item.label) },
                            label = { Text(item.label, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = HalleyColors.Primary,
                                selectedTextColor = HalleyColors.Primary,
                                indicatorColor = HalleyColors.Primary.copy(alpha = 0.14f),
                                unselectedIconColor = HalleyColors.TextSecondary,
                                unselectedTextColor = HalleyColors.TextSecondary
                            )
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                detail != null -> StockDetailScreen(detail!!, vm)
                showSettings -> SettingsScreen(vm)
                else -> when (tab) {
                    MainTab.Dashboard -> DashboardScreen(vm, onNavigate = { tab = it }, onOpenPortfolio = { page ->
                        portfolioPage = page
                        tab = MainTab.Portfolio
                    })
                    MainTab.Scan -> ScanScreen(vm)
                    MainTab.Stocks -> StocksScreen(vm)
                    MainTab.News -> NewsScreen(vm)
                    MainTab.Portfolio -> PortfolioScreen(vm, portfolioPage) { portfolioPage = it }
                }
            }
        }
    }
}
