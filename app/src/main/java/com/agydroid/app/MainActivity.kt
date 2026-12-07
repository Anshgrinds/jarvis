package com.agydroid.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.agydroid.app.ui.screens.AgentScreen
import com.agydroid.app.ui.screens.SettingsHealthScreen
import com.agydroid.app.ui.screens.SkillsScreen
import com.agydroid.app.ui.theme.AgyDroidTheme
import com.agydroid.app.ui.theme.OledSurface

sealed class AgyTab(val route: String, val label: String, val icon: ImageVector) {
    data object Agent : AgyTab("agent", "Agent", Icons.Rounded.AutoAwesome)
    data object Skills : AgyTab("skills", "Skills", Icons.Rounded.Description)
    data object Health : AgyTab("health", "Setup", Icons.Rounded.Tune)
}

private val agyTabs = listOf(AgyTab.Agent, AgyTab.Skills, AgyTab.Health)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as AgyDroidApplication).container

        setContent {
            AgyDroidTheme {
                val navController = rememberNavController()
                val backStack by navController.currentBackStackEntryAsState()
                val currentRoute = backStack?.destination?.route

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        NavigationBar(containerColor = OledSurface) {
                            agyTabs.forEach { tab ->
                                NavigationBarItem(
                                    selected = currentRoute == tab.route,
                                    onClick = {
                                        navController.navigate(tab.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label) }
                                )
                            }
                        }
                    }
                ) { padding ->
                    NavHost(
                        navController = navController,
                        startDestination = AgyTab.Agent.route,
                        modifier = Modifier.padding(padding)
                    ) {
                        composable(AgyTab.Agent.route) {
                            AgentScreen(
                                orchestrator = container.orchestrator,
                                configStore = container.configStore,
                                onOpenBrainSetup = {
                                    navController.navigate(AgyTab.Health.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            )
                        }
                        composable(AgyTab.Skills.route) {
                            SkillsScreen(
                                skillStore = container.skillStore,
                                onRunSkill = { skill ->
                                    container.orchestrator.submitCommand("Run ${skill.title} skill")
                                    navController.navigate(AgyTab.Agent.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            )
                        }
                        composable(AgyTab.Health.route) {
                            SettingsHealthScreen(
                                configStore = container.configStore,
                                skillStore = container.skillStore,
                                orchestrator = container.orchestrator
                            )
                        }
                    }
                }
            }
        }
    }
}
