package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.AppThemeMode
import com.example.viewmodel.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemeAndViewPersistenceRobolectricTest {

    private lateinit var app: Application

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("cg_ui_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun themeMode_and_viewModes_persist_across_viewModel_recreation() {
        val vm1 = MainViewModel(app)
        vm1.setThemeMode(AppThemeMode.LIGHT)
        vm1.setViewMode("employees", "list")
        vm1.setViewMode("tasks", "kanban")

        assertEquals(AppThemeMode.LIGHT, vm1.uiState.value.themeMode)
        assertEquals("list", vm1.getViewMode("employees", "cards"))
        assertEquals("kanban", vm1.getViewMode("tasks", "list"))

        // Recréation simulée après redémarrage
        val vm2 = MainViewModel(app)
        assertEquals(AppThemeMode.LIGHT, vm2.uiState.value.themeMode)
        assertEquals("list", vm2.getViewMode("employees", "cards"))
        assertEquals("kanban", vm2.getViewMode("tasks", "list"))

        vm2.setThemeMode(AppThemeMode.SYSTEM)
        val vm3 = MainViewModel(app)
        assertEquals(AppThemeMode.SYSTEM, vm3.uiState.value.themeMode)

        vm3.setThemeMode(AppThemeMode.DARK)
        val vm4 = MainViewModel(app)
        assertEquals(AppThemeMode.DARK, vm4.uiState.value.themeMode)
    }
}
