package com.scheduleplan.ui.screens.home

import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.health.HealthConnectManager
import com.scheduleplan.data.health.HealthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val checking: Boolean = true,
    val available: Boolean = true,
    val hasPermission: Boolean = false,
    val steps: Long? = null,
    val distanceMeters: Double? = null,
    val healthLoading: Boolean = false,
    val healthError: Boolean = false
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val healthConnectManager: HealthConnectManager,
    private val healthRepository: HealthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    val permissionContract: ActivityResultContract<Set<String>, Set<String>>? =
        healthConnectManager.createPermissionContract()

    val permissionRequest: Set<String>
        get() = healthConnectManager.requiredPermissions

    init {
        refreshPermissionState()
    }

    fun refreshPermissionState() {
        viewModelScope.launch {
            _uiState.value = HomeUiState(
                checking = true,
                available = healthConnectManager.sdkStatus == HealthConnectClient.SDK_AVAILABLE
            )
            val hasPermission = healthConnectManager.hasAllPermissions()
            _uiState.value = _uiState.value.copy(
                checking = false,
                hasPermission = hasPermission
            )
            if (hasPermission) {
                loadHealthData()
            }
        }
    }

    fun onPermissionResult(granted: Set<String>) {
        val hasPermission = healthConnectManager.requiredPermissions.all { it in granted }
        _uiState.value = _uiState.value.copy(
            checking = false,
            hasPermission = hasPermission
        )
        if (hasPermission) {
            loadHealthData()
        }
    }

    fun loadHealthData() {
        if (!_uiState.value.hasPermission) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                healthLoading = true,
                healthError = false
            )
            val data = healthRepository.readTodayStepsDistance()
            _uiState.value = _uiState.value.copy(
                healthLoading = false,
                steps = data?.steps,
                distanceMeters = data?.distanceMeters,
                healthError = data == null
            )
        }
    }
}
