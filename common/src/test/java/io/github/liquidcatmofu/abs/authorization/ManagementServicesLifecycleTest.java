package io.github.liquidcatmofu.abs.authorization;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class ManagementServicesLifecycleTest {
    @AfterEach void clear() { SpeechAuthorizationServiceRegistry.get().ifPresent(SpeechAuthorizationServiceRegistry::clear); }

    @Test void managementContractsFollowExpectedServiceIdentityAcrossRestart() {
        SpeechAuthorizationService proxy = SpeechAuthorizationServiceRegistry.delegating();
        assertThrows(IllegalStateException.class, SpeechAuthorizationServiceRegistry::management);
        DefaultSpeechAuthorizationService first = new DefaultSpeechAuthorizationService();
        SpeechAuthorizationServiceRegistry.set(first);
        ManagementServices firstManagement = SpeechAuthorizationServiceRegistry.management();
        SpeechAuthorizationServiceRegistry.set(first);
        assertSame(firstManagement, SpeechAuthorizationServiceRegistry.management());
        assertNotNull(firstManagement.organizations());
        assertNotNull(firstManagement.grants());
        assertNotNull(firstManagement.transfers());
        SpeechAuthorizationServiceRegistry.clear(new DefaultSpeechAuthorizationService());
        assertSame(firstManagement, SpeechAuthorizationServiceRegistry.management());
        SpeechAuthorizationServiceRegistry.clear(first);
        assertThrows(IllegalStateException.class, SpeechAuthorizationServiceRegistry::management);
        assertThrows(IllegalStateException.class, () -> proxy.issueHandle(SpeechActorRef.anonymous("test"),
                GlobalAuthorizationScope.INSTANCE, Instant.EPOCH));
        DefaultSpeechAuthorizationService second = new DefaultSpeechAuthorizationService();
        SpeechAuthorizationServiceRegistry.set(second);
        assertNotSame(firstManagement, SpeechAuthorizationServiceRegistry.management());
        SpeechAuthorizationServiceRegistry.clear(first);
        assertSame(second, SpeechAuthorizationServiceRegistry.get().orElseThrow());
    }
}
