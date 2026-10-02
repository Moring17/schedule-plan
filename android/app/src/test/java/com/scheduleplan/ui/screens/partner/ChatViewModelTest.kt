package com.scheduleplan.ui.screens.partner

import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.ai.OfflinePromptBuilder
import com.scheduleplan.data.focus.FocusReviewContextProvider
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.prefs.AiDirectPreferences
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.prefs.AiRouteMode
import com.scheduleplan.data.prefs.ThemePreferences
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.remote.AiEvent
import com.scheduleplan.data.repository.AiChatRepository
import com.scheduleplan.data.repository.AiFeaturesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private lateinit var dispatcher: TestDispatcher

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `partial reply remains visible and input unlocks after stream error`() = runTest(dispatcher) {
        val repository = mock(AiChatRepository::class.java)
        val aiFeaturesRepository = mock(AiFeaturesRepository::class.java)
        val directPreferences = mock(AiDirectPreferences::class.java)
        val themePreferences = mock(ThemePreferences::class.java)
        val promptBuilder = mock(OfflinePromptBuilder::class.java)
        `when`(repository.observeMessages()).thenReturn(emptyFlow())
        `when`(repository.sendMessage(message = "hello")).thenReturn(
            flowOf(AiEvent.Delta("完整回复"), AiEvent.Error("timeout"))
        )
        `when`(directPreferences.settings).thenReturn(
            flowOf(AiDirectSettings(routeMode = AiRouteMode.BACKEND))
        )
        `when`(themePreferences.settings).thenReturn(flowOf(ThemeSettings()))
        val viewModel = ChatViewModel(
            repository,
            aiFeaturesRepository,
            directPreferences,
            themePreferences,
            promptBuilder,
            FocusReviewContextProvider(mock(AppDatabase::class.java))
        )
        runCurrent()

        viewModel.onInputChange("hello")
        viewModel.send()
        runCurrent()

        val state = viewModel.uiState.value
        assertNotNull(state.streaming)
        assertEquals("完整回复", state.streaming!!.content)
        assertNotEquals(ChatConnection.STREAMING, state.connection)
        assertEquals("timeout", state.error)
        assertEquals("hello", state.input)
        viewModel.viewModelScope.cancel()
    }
}
