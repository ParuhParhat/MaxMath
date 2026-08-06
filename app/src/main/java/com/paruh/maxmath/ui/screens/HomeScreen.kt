@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.paruh.maxmath.ui.screens

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.AppLanguage
import com.paruh.maxmath.ui.AppLocale
import com.paruh.maxmath.ui.ModeIcons

private data class ModuleEntry(
    val route: String,
    val icon: ImageVector,
    val title: Int,
    val desc: Int,
)

private val modules = listOf(
    ModuleEntry("matrix", ModeIcons.Matrix, R.string.module_matrix, R.string.module_matrix_desc),
    ModuleEntry("system", ModeIcons.Equations, R.string.module_system, R.string.module_system_desc),
    ModuleEntry("polynomial", ModeIcons.Polynomial, R.string.module_polynomial, R.string.module_polynomial_desc),
    ModuleEntry("vector", ModeIcons.Vector, R.string.module_vector, R.string.module_vector_desc),
    ModuleEntry("quadratic", ModeIcons.Quadratic, R.string.module_quadratic, R.string.module_quadratic_desc),
    ModuleEntry("calculus", ModeIcons.Calculus, R.string.module_calculus, R.string.module_calculus_desc),
    ModuleEntry("plot", ModeIcons.Plot, R.string.module_plot, R.string.module_plot_desc),
)

@Composable
fun HomeScreen(onNavigate: (String) -> Unit) {
    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineLarge)
                        Text(
                            stringResource(R.string.home_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LanguageMenu()
                }
            }
            items(modules) { module ->
                Card(onClick = { onNavigate(module.route) }, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            module.icon,
                            contentDescription = stringResource(module.title),
                            modifier = Modifier.width(40.dp).height(40.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(stringResource(module.title), style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(module.desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun LanguageMenu() {
    val context = LocalContext.current
    val current = AppLocale.current(context)
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.testTag("language_menu_button"),
        ) {
            Icon(
                ModeIcons.LanguageGlobe,
                contentDescription = stringResource(R.string.language),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            AppLanguage.entries.forEach { language ->
                DropdownMenuItem(
                    text = { Text(stringResource(language.labelRes)) },
                    onClick = {
                        expanded = false
                        if (current != language) {
                            AppLocale.set(context, language)
                            (context as? Activity)?.recreate()
                        }
                    },
                )
            }
        }
    }
}
