package com.flymero.mifimanager.navigation

import androidx.lifecycle.ViewModel
import com.flymero.mifimanager.data.repository.MiFiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class SessionViewModel @Inject constructor(repository: MiFiRepository) : ViewModel() {
    val expired = repository.sessionExpired
}
