package com.freewave.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.freewave.app.ui.theme.FreeWaveTheme
import com.freewave.app.ui.theme.liquidGlass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

sealed class TopRoute(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    data object Home : TopRoute("home", "Home", Icons.Rounded.Home)
    data object Search : TopRoute("search", "Search", Icons.Rounded.Search)
    data object Library : TopRoute("library", "Library", Icons.Rounded.LibraryMusic)
    data object Settings : TopRoute("settings", "Settings", Icons.Rounded.Settings)
}

private val topRoutes = listOf(
    TopRoute.Home,
    TopRoute.Search,
    TopRoute.Library,
    TopRoute.Settings,
)

@Composable
fun FreeWaveShell() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val hazeState = rememberHazeState()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                MiniPlayerBar(
                    hazeState = hazeState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
                NavigationBar(
                    containerColor = Color.Black.copy(alpha = 0.85f),
                ) {
                    topRoutes.forEach { screen ->
                        val selected = currentDestination?.hierarchy?.any { it.route == screen.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(screen.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(screen.icon, contentDescription = screen.label) },
                            label = { Text(screen.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF0A141E),
                            MaterialTheme.colorScheme.background,
                        ),
                    ),
                ),
        ) {
            NavHost(
                navController = navController,
                startDestination = TopRoute.Home.route,
                modifier = Modifier.fillMaxSize(),
            ) {
                composable(TopRoute.Home.route) {
                    PlaceholderScreen("Home Feed (YTM + Quick Picks)", innerPadding)
                }
                composable(TopRoute.Search.route) {
                    PlaceholderScreen("Search YouTube Music & Local", innerPadding)
                }
                composable(TopRoute.Library.route) {
                    PlaceholderScreen("Library (YTM + Spotify + Local + Downloads)", innerPadding)
                }
                composable(TopRoute.Settings.route) {
                    PlaceholderScreen("Settings & Audio DSP", innerPadding)
                }
            }
        }
    }
}

@Composable
private fun MiniPlayerBar(
    hazeState: HazeState,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .liquidGlass(
                hazeState = hazeState,
                cornerRadius = 18.dp,
                useRefraction = true,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Nothing Playing",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Tap a track to start • DSP Ready",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        IconButton(onClick = { /* Chunk 4: Open EQ / Spatializer sheet */ }) {
            Icon(Icons.Rounded.Equalizer, contentDescription = "Audio Frequencies & EQ")
        }
        IconButton(onClick = { /* Chunk 3: Toggle Play/Pause */ }) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play or Pause")
        }
    }
}

@Composable
private fun PlaceholderScreen(
    title: String,
    contentPadding: PaddingValues,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun FreeWaveShellPreview() {
    FreeWaveTheme(amoledDark = true, dynamicColor = false) {
        FreeWaveShell()
    }
}
