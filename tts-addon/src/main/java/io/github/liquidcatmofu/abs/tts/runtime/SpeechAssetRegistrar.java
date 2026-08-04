package io.github.liquidcatmofu.abs.tts.runtime;

import io.github.liquidcatmofu.abs.speech.RegisteredSpeechAsset;

@FunctionalInterface
interface SpeechAssetRegistrar {
    RegisteredSpeechAsset register(byte[] ogg) throws Exception;
}
