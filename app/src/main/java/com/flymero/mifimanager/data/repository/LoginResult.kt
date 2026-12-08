package com.flymero.mifimanager.data.repository

enum class LoginResult {
    Success,
    InvalidCredentials,
    Unreachable,
    Timeout,
    InvalidResponse,
    Busy
}
