package local.aeion.forum;

import io.quarkus.test.junit.QuarkusTestProfile;
import java.util.Map;

/**
 * Feature 001: a profile of its own gives the settings HTTP suite a fresh disposable database, so
 * its first registration is deterministically the owner whose writes it proves, instead of
 * inheriting another suite's accounts.
 */
public class SettingsProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of("AGORA_SESSION_SECRET", "ephemeral-suite-secret-0123456789abcdef");
    }
}
