package moe.irochi.plugins.guroyeoksibal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class ConfigUpdaterTest {

    private static YamlConfiguration bundled() {
        return YamlConfiguration.loadConfiguration(
            new InputStreamReader(ConfigUpdaterTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8)
        );
    }

    private static YamlConfiguration user(String yaml) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        return config;
    }

    @Test
    void userValuesWinAndMissingKeysAreReported() throws Exception {
        YamlConfiguration bundled = bundled();
        List<String> added = ConfigUpdater.mergeInto(
            bundled,
            user("action: REPLACE\ncommands-full:\n  - 'x'\ntowny-filtered-channels: []\n")
        );

        assertEquals("REPLACE", bundled.getString("action"));
        assertEquals(List.of("x"), bundled.getStringList("commands-full"));
        assertEquals(List.of(), bundled.getStringList("towny-filtered-channels"));
        assertEquals("en", bundled.getString("fallback-language"));
        assertTrue(added.contains("fallback-language"));
        assertFalse(added.contains("action"));
        assertFalse(added.contains("commands-full"));
    }

    @Test
    void customTiersArePreserved() throws Exception {
        YamlConfiguration bundled = bundled();
        ConfigUpdater.mergeInto(bundled, user("chat-cooldown-tiers:\n  vip: 5\n  pro: 1\n"));

        assertEquals(5, bundled.getInt("chat-cooldown-tiers.vip"));
        assertEquals(1, bundled.getInt("chat-cooldown-tiers.pro"));
    }

    @Test
    void unchangedConfigReportsNothingAdded() throws Exception {
        YamlConfiguration bundled = bundled();
        List<String> added = ConfigUpdater.mergeInto(bundled, user(bundled().saveToString()));
        assertEquals(List.of(), added);
        assertEquals(bundled().saveToString(), bundled.saveToString());
    }
}
