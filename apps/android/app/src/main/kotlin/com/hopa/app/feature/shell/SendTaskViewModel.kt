package com.hopa.app.feature.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hopa.app.di.AppContainer
import com.hopa.app.link.remote.TaskSendState
import com.hopa.backend.devices.DeviceListException
import com.hopa.backend.devices.HouseholdDevice
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The "send a task to my computer" sheet: the household's devices, a goal, and
 * the peer's answer. A failure is a stable code only; a goal never reaches a
 * message or a log line.
 */
@HiltViewModel
class SendTaskViewModel @Inject constructor(
    private val container: AppContainer,
) : ViewModel() {
    private val _devices = MutableStateFlow<List<HouseholdDevice>>(emptyList())
    val devices: StateFlow<List<HouseholdDevice>> = _devices.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** The stable code of the failed device list, or null. */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    val sendState: StateFlow<TaskSendState> get() = container.sentTasks.state

    /** Called when the sheet appears: a fresh list and no stale answer. */
    fun open() {
        container.sentTasks.reset()
        loadDevices()
    }

    fun retry() = loadDevices()

    private fun loadDevices() {
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                val credentials = container.backend.credentials()
                if (credentials == null) {
                    _error.value = "E_AUTH"
                    return@launch
                }
                val listed = container.deviceList.list(credentials.gatewayUrl, credentials.accessToken)
                // This phone and a revoked device are not targets.
                _devices.value = listed.filter { !it.current && it.revokedAt == null }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: DeviceListException) {
                _error.value = failed.code
            } catch (failed: Exception) {
                _error.value = "E_SYNC"
            } finally {
                _loading.value = false
            }
        }
    }

    fun send(toDeviceId: String, toName: String, goal: String) {
        viewModelScope.launch {
            container.sentTasks.send(toDeviceId, toName, goal)
        }
    }
}
