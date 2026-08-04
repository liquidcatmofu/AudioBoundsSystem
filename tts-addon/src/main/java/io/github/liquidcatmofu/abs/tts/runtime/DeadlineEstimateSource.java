package io.github.liquidcatmofu.abs.tts.runtime;

interface DeadlineEstimateSource {
    RuntimeDeadlineEstimator.Estimate estimate(RuntimeVoiceProfile profile, int textLength);
}
