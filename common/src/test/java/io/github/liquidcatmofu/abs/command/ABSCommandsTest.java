package io.github.liquidcatmofu.abs.command;

import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ABSCommandsTest {
    @Test
    void parsesUnquotedCommaSeparatedPermissionsAndTrailingMinutes() {
        ABSCommands.ParsedPublicGrant parsed = ABSCommands.parsePublicGrant(
                "SPEECH_SYNTHESIZE,PREPARATION_JOB_MANAGE 120", 60);

        assertEquals(Set.of(SpeechPermission.SPEECH_SYNTHESIZE,
                SpeechPermission.PREPARATION_JOB_MANAGE), parsed.permissions());
        assertEquals(120, parsed.minutes());
    }

    @Test
    void usesDefaultMinutesWhenDurationIsOmitted() {
        assertEquals(60, ABSCommands.parsePublicGrant("SPEECH_VIEW", 60).minutes());
    }
}
