package com.flymero.mifimanager.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import com.flymero.mifimanager.data.repository.MiFiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class SessionViewModel @Inject constructor(private val repository: MiFiRepository) : ViewModel() {
    val expired = repository.sessionExpired
    val authenticated = repository.authenticated
    init { viewModelScope.launch { expired.collect { if (it) repository.invalidateSessionData() } } }
    fun setForeground(value: Boolean) = repository.setForeground(value)
}
