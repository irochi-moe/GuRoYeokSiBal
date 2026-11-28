package moe.irochi.plugins.guroyeoksibal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class ConfigUpdaterTest {

    private static YamlConfiguration bundled() {
        return YamlConfiguration.loadConfiguration(
            new InputStreamReader(ConfigUpdaterTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8)
        );
    }

    // Like JavaPlugin.getConfig(): the user's file with the jar's config.yml as defaults
    private static YamlConfiguration user(String yaml) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        config.setDefaults(bundled());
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
        assertTrue(added.contains("chat-cooldown-tiers.pro"));
        assertEquals(7, bundled.getInt("chat-cooldown-tiers.pro"));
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
    void deletedTiersStayDeleted() throws Exception {
        YamlConfiguration bundled = bundled();
        List<String> added = ConfigUpdater.mergeInto(bundled, user("chat-cooldown-tiers:\n  vip: 5\n"));
        assertEquals(Set.of("vip"), bundled.getConfigurationSection("chat-cooldown-tiers").getKeys(false));
        assertFalse(added.contains("chat-cooldown-tiers.pro"));

        YamlConfiguration emptied = bundled();
        ConfigUpdater.mergeInto(emptied, user("chat-cooldown-tiers: {}\n"));
        assertEquals(Set.of(), emptied.getConfigurationSection("chat-cooldown-tiers").getKeys(false));
    }

    @Test
    void unchangedConfigReportsNothingAdded() throws Exception {
        YamlConfiguration bundled = bundled();
        List<String> added = ConfigUpdater.mergeInto(bundled, user(bundled().saveToString()));
        assertEquals(List.of(), added);
        assertEquals(bundled().saveToString(), bundled.saveToString());
    }

    // sync() rewrites config.yml whenever the merged text differs, so the shipped file must already be in saveToString() form
    @Test
    void bundledConfigSurvivesRoundTrip() throws Exception {
        String raw = new String(
            ConfigUpdaterTest.class.getResourceAsStream("/config.yml").readAllBytes(),
            StandardCharsets.UTF_8
        );
        YamlConfiguration bundled = bundled();
        ConfigUpdater.mergeInto(bundled, user(raw));
        assertEquals(raw, bundled.saveToString());
    }
}
