package com.flymero.mifimanager.di

import com.flymero.mifimanager.data.local.CredentialCipher
import com.flymero.mifimanager.data.local.KeystoreCredentialCipher
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class CredentialModule {
    @Binds
    @Singleton
    abstract fun bindCredentialCipher(implementation: KeystoreCredentialCipher): CredentialCipher
}
