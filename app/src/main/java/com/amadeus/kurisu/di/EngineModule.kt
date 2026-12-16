package com.amadeus.kurisu.di

import com.amadeus.kurisu.core.audio.AndroidSpeechRecognizerSttEngine
import com.amadeus.kurisu.core.audio.SttEngine
import com.amadeus.kurisu.core.audio.TtsEngine
import com.amadeus.kurisu.core.audio.VoiceRouterTtsEngine
import com.amadeus.kurisu.core.llm.GeminiApiLlmBackend
import com.amadeus.kurisu.core.llm.LlmBackend
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class EngineModule {

    @Binds
    @Singleton
    abstract fun bindLlmBackend(impl: GeminiApiLlmBackend): LlmBackend

    @Binds
    @Singleton
    abstract fun bindSttEngine(impl: AndroidSpeechRecognizerSttEngine): SttEngine

    @Binds
    @Singleton
    abstract fun bindTtsEngine(impl: VoiceRouterTtsEngine): TtsEngine
}
